package pvrlabs.marketreplay;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.Servlet;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;

public final class PortfolioApplication {
    private static final System.Logger LOG = System.getLogger(PortfolioApplication.class.getName());

    private PortfolioApplication() {}

    static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    public static void main(String[] args) throws Exception {
        long started = System.currentTimeMillis();
        HikariDataSource dataSource = dataSource();
        Path baseDir = Files.createTempDirectory("tomcat-servlet-");
        Tomcat tomcat = new Tomcat();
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
                tomcat.stop();
                tomcat.destroy();
            } catch (LifecycleException failure) {
                LOG.log(System.Logger.Level.WARNING, "Tomcat shutdown failed", failure);
            }
            dataSource.close();
            deleteRecursively(baseDir);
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

            tomcat.setBaseDir(baseDir.toString());
            tomcat.setPort(Integer.parseInt(env("SERVER_PORT", "8080")));
            tomcat.setAddDefaultWebXmlToWebapp(false);
            tomcat.getConnector(); // Creates the default HTTP/1.1 connector with Tomcat's defaults.
            Context context = tomcat.addContext("", baseDir.toString());
            context.setParentClassLoader(PortfolioApplication.class.getClassLoader());
            addFilter(context, new StatLiteFilter(metrics));
            route(context, "portfolio", new PortfolioServlet(new PortfolioService(database, portfolios)), "/users/*");
            route(context, "quotes", new QuoteServlet(quotes), "/api/quotes/*");
            route(context, "readiness", new StatusServlet(readiness::isReady), "/readyz");
            route(context, "health", new StatusServlet(database::isUp), "/healthz");
            route(context, "metrics", new MetricsServlet(metrics), StatLiteFilter.METRICS_PATH);
            route(context, "fallback", new FallbackServlet(), "/");

            tomcat.start();
            scheduler[0].start();
            LOG.log(System.Logger.Level.INFO,
                    "Started embedded Tomcat in " + (System.currentTimeMillis() - started) + " ms");
        } catch (Exception | Error failure) {
            shutdown.run();
            throw failure;
        }
        tomcat.getServer().await();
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

    private static void addFilter(Context context, StatLiteFilter filter) {
        FilterDef definition = new FilterDef();
        definition.setFilterName("statlite");
        definition.setFilter(filter);
        context.addFilterDef(definition);
        FilterMap mapping = new FilterMap();
        mapping.setFilterName("statlite");
        mapping.addURLPattern("/*");
        mapping.setDispatcher("REQUEST");
        context.addFilterMap(mapping);
    }

    private static void route(Context context, String name, Servlet servlet, String pattern) {
        Tomcat.addServlet(context, name, servlet).setLoadOnStartup(1);
        context.addServletMappingDecoded(pattern, name);
    }

    private static void deleteRecursively(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort temp cleanup.
                }
            });
        } catch (IOException ignored) {
            // Best-effort temp cleanup.
        }
    }
}
