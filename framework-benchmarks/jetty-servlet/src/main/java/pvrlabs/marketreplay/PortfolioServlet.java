package pvrlabs.marketreplay;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;

final class PortfolioServlet extends HttpServlet {
    private static final System.Logger LOG = System.getLogger(PortfolioServlet.class.getName());
    private final PortfolioService service;

    PortfolioServlet(PortfolioService service) {
        this.service = service;
    }

    record QuantityRequest(BigDecimal quantity) {}

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) {
        execute(response, () -> {
            String[] parts = parts(request.getPathInfo());
            if (parts.length != 2) {
                Json.error(response, 404, "not_found");
                return;
            }
            long id = Long.parseLong(parts[0]);
            switch (parts[1]) {
                case "portfolio" -> Json.write(response, 200, service.portfolio(id));
                case "valuation" -> {
                    Portfolio portfolio = service.portfolio(id);
                    Json.write(response, 200, new Valuation(id, portfolio.totalValue()));
                }
                default -> Json.error(response, 404, "not_found");
            }
        });
    }

    @Override
    protected void doPut(HttpServletRequest request, HttpServletResponse response) {
        execute(response, () -> {
            String[] parts = parts(request.getPathInfo());
            if (parts.length != 3 || !"holdings".equals(parts[1])) {
                Json.error(response, 404, "not_found");
                return;
            }
            long id = Long.parseLong(parts[0]);
            QuantityRequest input = readQuantity(request);
            service.setQuantity(id, parts[2], input == null ? null : input.quantity());
            response.setStatus(204);
        });
    }

    private QuantityRequest readQuantity(HttpServletRequest request) {
        try {
            return Json.MAPPER.readValue(request.getInputStream().readAllBytes(), QuantityRequest.class);
        } catch (Exception failure) {
            throw new InvalidHoldingException();
        }
    }

    private static String[] parts(String pathInfo) {
        if (pathInfo == null || pathInfo.length() < 2 || pathInfo.charAt(0) != '/') {
            return new String[0];
        }
        return pathInfo.substring(1).split("/");
    }

    @FunctionalInterface
    private interface Handler {
        void handle() throws IOException;
    }

    private void execute(HttpServletResponse response, Handler handler) {
        try {
            handler.handle();
        } catch (InvalidHoldingException failure) {
            writeError(response, 400, "invalid_holding");
        } catch (UserNotFoundException failure) {
            writeError(response, 404, "user_not_found");
        } catch (MarketPricesUnavailableException failure) {
            writeError(response, 503, "market_prices_unavailable");
        } catch (NumberFormatException failure) {
            writeError(response, 400, "invalid_user_id");
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.ERROR, "Portfolio request failed", failure);
            writeError(response, 500, "internal_error");
        }
    }

    private static void writeError(HttpServletResponse response, int status, String code) {
        if (response.isCommitted()) {
            return;
        }
        try {
            Json.error(response, status, code);
        } catch (IOException ignored) {
            // Response is already failing.
        }
    }
}
