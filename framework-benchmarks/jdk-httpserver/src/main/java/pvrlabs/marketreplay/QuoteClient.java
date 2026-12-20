package pvrlabs.marketreplay;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

final class QuoteClient {
    private final HttpClient httpClient;
    private final HttpRequest request;

    QuoteClient(URI quotesUri) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        this.request = HttpRequest.newBuilder(quotesUri).timeout(Duration.ofSeconds(5)).GET().build();
    }

    QuoteBatch fetch() throws IOException, InterruptedException {
        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("fixture returned HTTP " + response.statusCode());
        }
        return Json.MAPPER.readValue(response.body(), QuoteBatch.class);
    }
}
