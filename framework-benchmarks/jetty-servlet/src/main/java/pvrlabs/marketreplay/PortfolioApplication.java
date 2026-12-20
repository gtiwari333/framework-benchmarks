package pvrlabs.marketreplay;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Servlet;
import java.net.URI;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.jetty.ee11.servlet.FilterHolder;
import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;

public final class PortfolioApplication {
    private static final System.Logger LOG = System.getLogger(PortfolioApplication.class.getName());

    private PortfolioApplication() {}

    static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    public static void main(String[] args) throws Exception {
        long started = System.currentTimeMillis();
        HikariDataSource dataSource = dataSource();
        Server server = new Server(); // Jetty's default QueuedThreadPool (8..200 threads).
        QuotePollScheduler[] scheduler = new QuotePollScheduler[1];
        AtomicBoolean stopped = new AtomicBoolean();
        Runnable shutdown = () -> {
            if (!stopped.compareAndSet(false, true)) {
                return;
            }
            if (scheduler[0] != null) {
                scheduler[0].stop();
            }
            try {
                server.stop();
            } catch (Exception failure) {
                LOG.log(System.Logger.Level.WARNING, "Jetty shutdown failed", failure);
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

            ServerConnector connector = new ServerConnector(server); // Default HTTP/1.1 connector.
            connector.setPort(Integer.parseInt(env("SERVER_PORT", "8080")));
            server.addConnector(connector);
            ServletContextHandler context = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
            context.setContextPath("/");
            context.addFilter(new FilterHolder(new StatLiteFilter(metrics)), "/*", EnumSet.of(DispatcherType.REQUEST));
            route(context, new PortfolioServlet(new PortfolioService(database, portfolios)), "/users/*");
            route(context, new QuoteServlet(quotes), "/api/quotes/*");
            route(context, new StatusServlet(readiness::isReady), "/readyz");
            route(context, new StatusServlet(database::isUp), "/healthz");
            route(context, new MetricsServlet(metrics), StatLiteFilter.METRICS_PATH);
            route(context, new FallbackServlet(), "/");
            server.setHandler(context);

            server.start();
            scheduler[0].start();
            LOG.log(System.Logger.Level.INFO,
                    "Started embedded Jetty in " + (System.currentTimeMillis() - started) + " ms");
        } catch (Exception | Error failure) {
            shutdown.run();
            throw failure;
        }
        server.join();
        shutdown.run();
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

    private static void route(ServletContextHandler context, Servlet servlet, String pattern) {
        ServletHolder holder = new ServletHolder(servlet);
        holder.setInitOrder(1);
        context.addServlet(holder, pattern);
    }
}
