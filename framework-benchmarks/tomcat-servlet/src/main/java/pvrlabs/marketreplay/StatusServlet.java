package pvrlabs.marketreplay;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Serves {"status":"UP"} with 200, or {"status":"DOWN"} with 503. */
final class StatusServlet extends HttpServlet {
    private final BooleanSupplier check;

    StatusServlet(BooleanSupplier check) {
        this.check = check;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        boolean up = check.getAsBoolean();
        Json.write(response, up ? 200 : 503, Map.of("status", up ? "UP" : "DOWN"));
    }
}
