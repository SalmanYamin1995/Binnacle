package dev.binnacle.dashboard;

import static dev.binnacle.dashboard.Fixtures.player;
import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.Gson;
import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.Tokens;
import dev.binnacle.protocol.Update;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

/** A running dashboard on a spare port, and the requests tests make of it. */
abstract class ServerFixture {
    static final String SECRET = "test-secret-0123456789";
    @TempDir Path dir;
    DashboardServer server;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void start() throws Exception {
        server = new DashboardServer(new InetSocketAddress("127.0.0.1", 0), SECRET,
                new PlayerStore(dir.resolve("p.json")), new Auth(), new Accounts(dir.resolve("a.json")),
                new MapStore(dir.resolve("map")), false, dir.resolve("icons"), true,
                new Preferences(dir.resolve("prefs.json")));
        server.start();
    }

    @AfterEach void stop() { server.stop(); }

    HttpResponse<String> send(HttpRequest.Builder b, String path) throws Exception {
        return http.send(b.uri(URI.create("http://127.0.0.1:" + server.port() + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String path, Object body, String... headers) throws Exception {
        var request = HttpRequest.newBuilder().header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(new Gson().toJson(body)));
        if (headers.length > 0) request.headers(headers);
        return send(request, path);
    }

    int ingest(String path, Object body) throws Exception {
        return post(path, body, "Authorization", "Bearer " + SECRET).statusCode();
    }

    String register(String name) throws Exception {
        var response = post("/api/register", Map.of("username", name, "password", "password123"));
        assertEquals(204, response.statusCode());
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    String claim(String cookie, String uuid) throws Exception {
        String token = Tokens.random();
        assertEquals(204, ingest("/api/ingest/claim", new ClaimLink(Tokens.hash(token), uuid, "name-" + uuid)));
        assertEquals(204, post("/api/claim", Map.of("token", token), "Cookie", cookie).statusCode());
        return token;
    }

    String players(String cookie) throws Exception {
        return send(HttpRequest.newBuilder().header("Cookie", cookie), "/api/players").body();
    }

    void twoPlayers() throws Exception {
        ingest("/api/ingest/update", new Update(true, List.of(player("aaa", false), player("bbb", true))));
    }
}
