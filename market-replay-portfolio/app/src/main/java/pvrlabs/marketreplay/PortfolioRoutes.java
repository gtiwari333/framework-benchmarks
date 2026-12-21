package pvrlabs.marketreplay;

import static org.springframework.web.servlet.function.RequestPredicates.method;
import static org.springframework.web.servlet.function.RequestPredicates.path;
import static org.springframework.web.servlet.function.RouterFunctions.route;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The portfolio and quote API as Spring MVC functional endpoints. They skip the annotated-controller machinery
 * (argument resolvers, return-value handlers, session attributes, async request wrapping) that JFR showed on every
 * request.
 *
 * <p>The HTTP behaviour is the annotated controllers' own, response for response: exceptions go through the same
 * resolvers (PortfolioExceptionHandler's ProblemDetails, Spring's 400/405/406/415), GET routes answer HEAD, OPTIONS
 * lists the allowed methods, a wrong method is 405 with Allow, and the metrics keep the route as the uri tag.
 */
@Configuration(proxyBeanMethods = false)
class PortfolioRoutes {
    record QuantityRequest(BigDecimal quantity) {}

    private static final String PORTFOLIO = "/users/{id}/portfolio";
    private static final String VALUATION = "/users/{id}/valuation";
    private static final String HOLDING = "/users/{id}/holdings/{symbol}";
    private static final String LATEST = "/api/quotes/latest";
    private static final String HISTORY = "/api/quotes/history";
    private static final List<MediaType> JSON = List.of(MediaType.APPLICATION_JSON);

    @Bean
    RouterFunction<ServerResponse> portfolioApi(PortfolioService service, QuoteRepository quotes) {
        return route()
                .route(read(PORTFOLIO), request -> json(request, service.portfolio(userId(request))))
                .route(read(VALUATION), request -> {
                    long id = userId(request);
                    return json(request, new Valuation(id, service.portfolio(id).totalValue()));
                })
                .route(path(HOLDING).and(method(HttpMethod.PUT)), request -> {
                    long id = userId(request);
                    QuantityRequest body = request.body(QuantityRequest.class);
                    if (body == null) { // a JSON null, which @RequestBody treats as a missing body
                        throw new HttpMessageNotReadableException("Required request body is missing",
                                new ServletServerHttpRequest(request.servletRequest()));
                    }
                    service.setQuantity(id, request.pathVariable("symbol"), body.quantity());
                    return ServerResponse.noContent().build();
                })
                .route(read(LATEST), request -> json(request, quotes.latest()))
                .route(read(HISTORY), request -> json(request, quotes.history()))
                // what RequestMappingHandlerMapping does for a known path and another method
                .route(path(PORTFOLIO).or(path(VALUATION)).or(path(LATEST)).or(path(HISTORY)), otherMethod("GET"))
                .route(path(HOLDING), otherMethod("PUT"))
                .build();
    }

    private static RequestPredicate read(String pattern) {
        return path(pattern).and(method(HttpMethod.GET).or(method(HttpMethod.HEAD)));
    }

    /** Like {@code @ResponseBody}: 406 unless the client accepts JSON. */
    private static ServerResponse json(ServerRequest request, Object body) throws HttpMediaTypeNotAcceptableException {
        List<MediaType> accept = request.headers().accept();
        if (!accept.isEmpty() && accept.stream().noneMatch(MediaType.APPLICATION_JSON::isCompatibleWith)) {
            throw new HttpMediaTypeNotAcceptableException(JSON);
        }
        return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /** OPTIONS lists the allowed methods; any other method is 405 with Allow. Both are recorded without a route. */
    private static HandlerFunction<ServerResponse> otherMethod(String allowed) {
        return request -> {
            ServerHttpObservationFilter.findObservationContext(request.servletRequest())
                    .ifPresent(context -> context.setPathPattern(null));
            if (request.method() == HttpMethod.OPTIONS) {
                return ServerResponse.ok().header(HttpHeaders.ALLOW, allowed.equals("GET")
                        ? "GET,HEAD,OPTIONS" : allowed + ",OPTIONS").build();
            }
            throw new HttpRequestMethodNotSupportedException(request.method().name(), List.of(allowed));
        };
    }

    /** Like {@code @PathVariable long id}: a value that is not a long is Spring's 400 type mismatch. */
    private static long userId(ServerRequest request) {
        String id = request.pathVariable("id");
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw new TypeMismatchException(id, long.class, e);
        }
    }
}
