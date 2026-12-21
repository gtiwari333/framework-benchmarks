package pvrlabs.marketreplay;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

// Global, so that it also applies to the functional endpoints in PortfolioRoutes (they have no controller type).
@RestControllerAdvice
class PortfolioExceptionHandler {
    @ExceptionHandler(InvalidHoldingException.class)
    ProblemDetail invalidHolding(InvalidHoldingException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(UserNotFoundException.class)
    ProblemDetail userNotFound(UserNotFoundException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(MarketPricesUnavailableException.class)
    ProblemDetail missingPrices(MarketPricesUnavailableException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
    }
}
