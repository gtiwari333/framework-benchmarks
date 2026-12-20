package pvrlabs.marketreplay;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Routes the Portfolio API. Request decoding and response writing stay on the event loop;
 * every route that touches JDBC runs on the blocking worker pool.
 */
@ChannelHandler.Sharable
final class HttpHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
    private static final System.Logger LOG = System.getLogger(HttpHandler.class.getName());
    static final String METRICS_PATH = "/statlite/metrics";

    record QuantityRequest(BigDecimal quantity) {}

    private record Reply(int status, Object body) {}

    private final PortfolioService portfolios;
    private final QuoteRepository quotes;
    private final ReadinessService readiness;
    private final Database database;
    private final StatLiteMetrics metrics;
    private final Executor workers;

    HttpHandler(PortfolioService portfolios, QuoteRepository quotes, ReadinessService readiness,
            Database database, StatLiteMetrics metrics, Executor workers) {
        this.portfolios = portfolios;
        this.quotes = quotes;
        this.readiness = readiness;
        this.database = database;
        this.metrics = metrics;
        this.workers = workers;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
        long started = System.nanoTime();
        boolean keepAlive = HttpUtil.isKeepAlive(request);
        String path = new QueryStringDecoder(request.uri()).path();
        HttpMethod method = request.method();
        if (METRICS_PATH.equals(path) && HttpMethod.GET.equals(method)) {
            // Scrapes are not counted, matching the servlet candidates' filter.
            write(ctx, new Reply(200, metrics.snapshot()), keepAlive);
            return;
        }
        // The request buffer is released when this method returns; copy the body first.
        byte[] body = ByteBufUtil.getBytes(request.content());
        try {
            workers.execute(() -> {
                Reply reply = handle(method, path, body);
                metrics.record(reply.status(), System.nanoTime() - started);
                write(ctx, reply, keepAlive);
            });
        } catch (RejectedExecutionException saturated) {
            Reply reply = error(503, "server_busy");
            metrics.record(reply.status(), System.nanoTime() - started);
            write(ctx, reply, keepAlive);
        }
    }

    private Reply handle(HttpMethod method, String path, byte[] body) {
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

    private Reply route(HttpMethod method, String path, byte[] body) {
        boolean get = HttpMethod.GET.equals(method);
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
                    if (!HttpMethod.PUT.equals(method)) {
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

    private static void write(ChannelHandlerContext ctx, Reply reply, boolean keepAlive) {
        FullHttpResponse response;
        HttpResponseStatus status = HttpResponseStatus.valueOf(reply.status());
        if (reply.body() == null) {
            response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status);
        } else {
            byte[] json = Json.MAPPER.writeValueAsBytes(reply.body());
            response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(json));
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, HttpHeaderValues.APPLICATION_JSON);
            response.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, json.length);
        }
        if (keepAlive) {
            HttpUtil.setKeepAlive(response, true);
            ctx.writeAndFlush(response);
        } else {
            response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        LOG.log(System.Logger.Level.DEBUG, "Closing connection after channel failure", cause);
        ctx.close();
    }
}
