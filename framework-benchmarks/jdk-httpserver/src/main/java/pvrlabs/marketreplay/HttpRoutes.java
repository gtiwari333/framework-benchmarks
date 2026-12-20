package pvrlabs.marketreplay;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.util.Map;

/** Routes the Portfolio API on the JDK's built-in {@code com.sun.net.httpserver}. */
final class HttpRoutes implements HttpHandler {
    private static final System.Logger LOG = System.getLogger(HttpRoutes.class.getName());
    static final String METRICS_PATH = "/statlite/metrics";

    record QuantityRequest(BigDecimal quantity) {}

    private record Reply(int status, Object body) {}

    private final PortfolioService portfolios;
    private final QuoteRepository quotes;
    private final ReadinessService readiness;
    private final Database database;
    private final StatLiteMetrics metrics;

    HttpRoutes(PortfolioService portfolios, QuoteRepository quotes, ReadinessService readiness,
            Database database, StatLiteMetrics metrics) {
        this.portfolios = portfolios;
        this.quotes = quotes;
        this.readiness = readiness;
        this.database = database;
        this.metrics = metrics;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        long started = System.nanoTime();
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            byte[] body;
            try (InputStream in = exchange.getRequestBody()) {
                body = in.readAllBytes(); // Always drain, so the connection can be reused.
            }
            if (METRICS_PATH.equals(path) && "GET".equals(method)) {
                // Scrapes are not counted, matching the other candidates.
                send(exchange, new Reply(200, metrics.snapshot()));
                return;
            }
            Reply reply = dispatch(method, path, body);
            metrics.record(reply.status(), System.nanoTime() - started);
            send(exchange, reply);
        }
    }

    private Reply dispatch(String method, String path, byte[] body) {
        try {
            return route(method, path, body);
        } catch (InvalidHoldingException failure) {
            return error(400, "invalid_holding");
        } catch (UserNotFoundException failure) {
            return error(404, "user_not_found");
        } catch (MarketPricesUnavailableException failure) {
            return error(503, "market_prices_unavailable");
        } catch (NumberFormatException failure) {
            return error(400, "invalid_user_id");
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.ERROR, "Portfolio request failed", failure);
            return error(500, "internal_error");
        }
    }

    private Reply route(String method, String path, byte[] body) {
        boolean get = "GET".equals(method);
        switch (path) {
            case "/readyz" -> {
                return get ? status(readiness.isReady()) : methodNotAllowed();
            }
            case "/healthz" -> {
                return get ? status(database.isUp()) : methodNotAllowed();
            }
            case "/api/quotes/latest" -> {
                return get ? new Reply(200, quotes.latest()) : methodNotAllowed();
            }
            case "/api/quotes/history" -> {
                return get ? new Reply(200, quotes.history()) : methodNotAllowed();
            }
            default -> {
                // /users/{id}/portfolio, /users/{id}/valuation, /users/{id}/holdings/{symbol}
                String[] parts = path.split("/");
                if (parts.length < 4 || !parts[0].isEmpty() || !"users".equals(parts[1])) {
                    return error(404, "not_found");
                }
                if (parts.length == 4 && "portfolio".equals(parts[3])) {
                    return get ? new Reply(200, portfolios.portfolio(Long.parseLong(parts[2]))) : methodNotAllowed();
                }
                if (parts.length == 4 && "valuation".equals(parts[3])) {
                    if (!get) {
                        return methodNotAllowed();
                    }
                    long id = Long.parseLong(parts[2]);
                    return new Reply(200, new Valuation(id, portfolios.portfolio(id).totalValue()));
                }
                if (parts.length == 5 && "holdings".equals(parts[3])) {
                    if (!"PUT".equals(method)) {
                        return methodNotAllowed();
                    }
                    long id = Long.parseLong(parts[2]);
                    QuantityRequest input = readQuantity(body);
                    portfolios.setQuantity(id, parts[4], input == null ? null : input.quantity());
                    return new Reply(204, null);
                }
                return error(404, "not_found");
            }
        }
    }

    private static QuantityRequest readQuantity(byte[] body) {
        try {
            return Json.MAPPER.readValue(body, QuantityRequest.class);
        } catch (RuntimeException failure) {
            throw new InvalidHoldingException();
        }
    }

    private static Reply status(boolean up) {
        return new Reply(up ? 200 : 503, Map.of("status", up ? "UP" : "DOWN"));
    }

    private static Reply methodNotAllowed() {
        return error(405, "method_not_allowed");
    }

    private static Reply error(int status, String code) {
        return new Reply(status, Map.of("error", code));
    }

    private static void send(HttpExchange exchange, Reply reply) throws IOException {
        if (reply.body() == null) {
            exchange.sendResponseHeaders(reply.status(), -1); // No body.
            return;
        }
        byte[] json = Json.MAPPER.writeValueAsBytes(reply.body());
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), json.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(json);
        }
    }
}
