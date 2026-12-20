package pvrlabs.marketreplay;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import java.net.URI;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class PortfolioApplication {
    private static final System.Logger LOG = System.getLogger(PortfolioApplication.class.getName());

    private PortfolioApplication() {}

    static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    public static void main(String[] args) throws Exception {
        long started = System.currentTimeMillis();
        HikariDataSource dataSource = dataSource();
        // Netty's default event loop size: two threads per available processor.
        EventLoopGroup group = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());
        ThreadPoolExecutor workers = workers();
        QuotePollScheduler[] scheduler = new QuotePollScheduler[1];
        Channel[] channel = new Channel[1];
        AtomicBoolean stopped = new AtomicBoolean();
        Runnable shutdown = () -> {
            if (!stopped.compareAndSet(false, true)) {
                return;
            }
            if (scheduler[0] != null) {
                scheduler[0].stop();
            }
            if (channel[0] != null) {
                channel[0].close().awaitUninterruptibly(5, TimeUnit.SECONDS);
            }
            group.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
            workers.shutdown();
            try {
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    workers.shutdownNow();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            dataSource.close();
        };
        Runtime.getRuntime().addShutdownHook(new Thread(shutdown, "portfolio-shutdown"));
        try {
            Database database = new Database(dataSource);
            PortfolioRepository portfolios = new PortfolioRepository(database);
            QuoteRepository quotes = new QuoteRepository(database);
            PortfolioInitializer.initialize(database, portfolios,
                    Integer.parseInt(env("PORTFOLIO_SEED_USERS", "1000")));
            ReadinessService readiness = new ReadinessService(portfolios, quotes);
            StatLiteMetrics metrics = new StatLiteMetrics();
            scheduler[0] = new QuotePollScheduler(
                    new QuoteSyncService(new QuoteClient(
                            URI.create(env("MARKET_FIXTURE_URL", "http://127.0.0.1:8090/quotes"))), quotes),
                    Boolean.parseBoolean(env("MARKET_POLL_ENABLED", "true")),
                    Long.parseLong(env("MARKET_POLL_INTERVAL_MS", "60000")),
                    Long.parseLong(env("MARKET_POLL_INITIAL_DELAY_MS", "0")));
            HttpHandler handler = new HttpHandler(new PortfolioService(database, portfolios), quotes,
                    readiness, database, metrics, workers);

            channel[0] = new ServerBootstrap()
                    .group(group)
                    .channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline().addLast(new HttpServerCodec(), new HttpObjectAggregator(1 << 20), handler);
                        }
                    })
                    .bind(Integer.parseInt(env("SERVER_PORT", "8080")))
                    .sync()
                    .channel();
            scheduler[0].start();
            LOG.log(System.Logger.Level.INFO,
                    "Started Netty HTTP in " + (System.currentTimeMillis() - started) + " ms");
        } catch (Exception | Error failure) {
            shutdown.run();
            throw failure;
        }
        channel[0].closeFuture().sync();
        shutdown.run();
    }

    /**
     * JDBC blocks, so it must stay off the event loop. The worker pool mirrors the
     * servlet containers' defaults: threads start on demand, up to 200.
     */
    private static ThreadPoolExecutor workers() {
        AtomicInteger count = new AtomicInteger();
        ThreadPoolExecutor workers = new ThreadPoolExecutor(10, 200, 60, TimeUnit.SECONDS,
                new SynchronousQueue<>(), runnable -> {
                    Thread thread = new Thread(runnable, "http-worker-" + count.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        return workers;
    }

    private static HikariDataSource dataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(env("MARKET_DB_URL", "jdbc:postgresql://127.0.0.1:15432/fb_baseline"));
        config.setUsername(env("MARKET_DB_USER", "fb_baseline"));
        config.setPassword(env("MARKET_DB_PASSWORD", "fb_baseline"));
        // A fixed pool of four connections, like every other candidate.
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(4);
        config.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        config.setPoolName("portfolio-pool");
        return new HikariDataSource(config);
    }
}
