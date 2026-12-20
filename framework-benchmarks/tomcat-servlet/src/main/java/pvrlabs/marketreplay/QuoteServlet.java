package pvrlabs.marketreplay;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

final class QuoteServlet extends HttpServlet {
    private final QuoteRepository repository;

    QuoteServlet(QuoteRepository repository) {
        this.repository = repository;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getPathInfo();
        if ("/latest".equals(path)) {
            Json.write(response, 200, repository.latest());
        } else if ("/history".equals(path)) {
            Json.write(response, 200, repository.history());
        } else {
            Json.error(response, 404, "not_found");
        }
    }
}
