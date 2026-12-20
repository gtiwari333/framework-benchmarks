package pvrlabs.marketreplay;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

final class StatLiteFilter implements Filter {
    static final String METRICS_PATH = "/statlite/metrics";
    private final StatLiteMetrics metrics;

    StatLiteFilter(StatLiteMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (METRICS_PATH.equals(((HttpServletRequest) request).getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            metrics.record(((HttpServletResponse) response).getStatus(), System.nanoTime() - started);
        }
    }
}
