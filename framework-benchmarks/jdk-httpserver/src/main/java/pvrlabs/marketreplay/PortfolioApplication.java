package pvrlabs.marketreplay;

import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.net.InetSocketAddress;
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
        ThreadPoolExecutor requests = requests();
        HttpServer server = HttpServer.create(); // Bound below, once the app is ready.
        QuotePollScheduler[] scheduler = new QuotePollScheduler[1];
        AtomicBoolean bound = new AtomicBoolean();
        AtomicBoolean stopped = new AtomicBoolean();
        Runnable shutdown = () -> {
            if (!stopped.compareAndSet(false, true)) {
                return;
            }
            if (scheduler[0] != null) {
                scheduler[0].stop();
            }
            if (bound.get()) {
                server.stop(1); // Seconds to let in-flight exchanges finish.
            }
            requests.shutdown();
            try {
                if (!requests.awaitTermination(5, TimeUnit.SECONDS)) {
                    requests.shutdownNow();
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

            server.bind(new InetSocketAddress(Integer.parseInt(env("SERVER_PORT", "8080"))), 0);
            bound.set(true);
            server.createContext("/", new HttpRoutes(new PortfolioService(database, portfolios), quotes,
                    readiness, database, metrics));
            server.setExecutor(requests);
            server.start();
            scheduler[0].start();
            LOG.log(System.Logger.Level.INFO,
                    "Started JDK HttpServer in " + (System.currentTimeMillis() - started) + " ms");
        } catch (Exception | Error failure) {
            shutdown.run();
            throw failure;
        }
    }

    /**
     * Platform request threads, like the Tomcat, Jetty and Netty candidates: threads start
     * on demand, up to 200, matching the servlet containers' default request pools.
     */
    private static ThreadPoolExecutor requests() {
        AtomicInteger count = new AtomicInteger();
        return new ThreadPoolExecutor(10, 200, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), runnable -> {
            Thread thread = new Thread(runnable, "http-worker-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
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
