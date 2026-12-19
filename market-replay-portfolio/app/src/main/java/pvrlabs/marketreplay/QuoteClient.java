package pvrlabs.marketreplay;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class QuoteClient {
    private final URI quotesUri;
    private final HttpClient httpClient;
    private final JsonMapper objectMapper;
    private final HttpRequest request;

    QuoteClient(
            @Value("${market.fixture-url:http://127.0.0.1:8090/quotes}") URI quotesUri,
            JsonMapper objectMapper) {
        this.quotesUri = quotesUri;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        this.request = HttpRequest.newBuilder(quotesUri).timeout(Duration.ofSeconds(5)).GET().build();
    }

    QuoteBatch fetch() throws IOException, InterruptedException {
        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("fixture returned HTTP " + response.statusCode());
        }
        return objectMapper.readValue(response.body(), QuoteBatch.class);
    }
}
