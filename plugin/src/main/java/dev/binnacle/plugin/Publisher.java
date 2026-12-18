package dev.binnacle.plugin;

import com.google.gson.Gson;
import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.MapUpdate;
import dev.binnacle.protocol.Update;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/** Sends data to the dashboard off the main thread. Futures complete with false on any failure. */
final class Publisher {
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    private final Gson gson = new Gson();
    private final AtomicBoolean failing = new AtomicBoolean();
    private final String base;
    private final String secret;
    private final Logger log;

    Publisher(String base, String secret, Logger log) {
        this.base = base.replaceAll("/+$", "");
        this.secret = secret;
        this.log = log;
    }

    CompletableFuture<Boolean> update(Update update) {
        return post("/api/ingest/update", update);
    }

    CompletableFuture<Boolean> claim(ClaimLink link) {
        return post("/api/ingest/claim", link);
    }

    CompletableFuture<Boolean> map(MapUpdate update) {
        return post("/api/ingest/map", update);
    }

    private CompletableFuture<Boolean> post(String path, Object body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + secret)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(body)))
                .build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .handle((response, error) -> {
                    boolean ok = error == null && response.statusCode() == 204;
                    if (!ok && failing.compareAndSet(false, true)) {
                        log.warning("Cannot reach the dashboard at " + base + ": "
                                + (error != null ? error.getMessage() : "HTTP " + response.statusCode()));
                    } else if (ok && failing.compareAndSet(true, false)) {
                        log.info("Dashboard connection restored.");
                    }
                    return ok;
                });
    }
}
