package pvrlabs.marketreplay;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

final class MetricsServlet extends HttpServlet {
    private final StatLiteMetrics metrics;

    MetricsServlet(StatLiteMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Json.write(response, 200, metrics.snapshot());
    }
}
