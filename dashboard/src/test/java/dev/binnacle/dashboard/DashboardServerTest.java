package dev.binnacle.dashboard;

import static dev.binnacle.dashboard.Fixtures.player;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.MapUpdate;
import dev.binnacle.protocol.Tokens;
import dev.binnacle.protocol.Update;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DashboardServerTest {
    static final String SECRET = "test-secret-0123456789";
    @TempDir Path dir;
    DashboardServer server;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void start() throws Exception {
        server = new DashboardServer(new InetSocketAddress("127.0.0.1", 0), SECRET,
                new PlayerStore(dir.resolve("p.json")), new Auth(), new Accounts(dir.resolve("a.json")),
                new MapStore(dir.resolve("map")), false, dir.resolve("icons"), true);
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

    @Test void ingestNeedsTheSecret() throws Exception {
        assertEquals(401, post("/api/ingest/update", new Update(true, List.of()),
                "Authorization", "Bearer wrong").statusCode());
        assertEquals(400, ingest("/api/ingest/update", "nonsense"));
    }

    @Test void viewingNeedsSignIn() throws Exception {
        assertEquals(401, send(HttpRequest.newBuilder(), "/api/players").statusCode());
    }

    @Test void newAccountSeesNobodyUntilItClaims() throws Exception {
        twoPlayers();
        String cookie = register("newbie");
        assertFalse(players(cookie).contains("name-"));
        claim(cookie, "aaa");
        assertTrue(players(cookie).contains("name-aaa"));
        assertFalse(players(cookie).contains("name-bbb"));
    }

    @Test void opSeesEveryoneUntilDeopped() throws Exception {
        twoPlayers();
        String cookie = register("boss");
        claim(cookie, "bbb");
        assertTrue(players(cookie).contains("name-aaa"));
        ingest("/api/ingest/update", new Update(true, List.of(player("aaa", false), player("bbb", false))));
        assertFalse(players(cookie).contains("name-aaa"));
    }

    @Test void attemptLimitIsPerClientBehindAProxy() throws Exception {
        var login = Map.of("username", "someone", "password", "nope-nope");
        for (int i = 0; i < Auth.MAX_ATTEMPTS; i++) post("/api/login", login, "X-Forwarded-For", "203.0.113.1");
        assertEquals(429, post("/api/login", login, "X-Forwarded-For", "203.0.113.1").statusCode());
        // Only the last entry is the proxy's own; anything before it came from the client.
        assertEquals(429, post("/api/login", login, "X-Forwarded-For", "198.51.100.7, 203.0.113.1").statusCode());
        assertEquals(403, post("/api/login", login, "X-Forwarded-For", "203.0.113.2").statusCode());
    }

    @Test void offlineOpLosesAccessWhenDeopped() throws Exception {
        String cookie = register("boss");
        ingest("/api/ingest/update", new Update(true, List.of(player("aaa", false), player("bbb", true)), List.of("bbb")));
        claim(cookie, "bbb");
        ingest("/api/ingest/update", new Update(true, List.of(player("aaa", false)), List.of("bbb")));
        assertTrue(players(cookie).contains("name-aaa"), "an offline op keeps access");
        ingest("/api/ingest/update", new Update(true, List.of(player("aaa", false)), List.of()));
        assertFalse(players(cookie).contains("name-aaa"), "a de-opped offline player does not");
    }

    @Test void playerDataIsCompressedForClientsThatAcceptIt() throws Exception {
        twoPlayers();
        String cookie = register("zipper");
        claim(cookie, "bbb");
        var request = HttpRequest.newBuilder().header("Cookie", cookie).header("Accept-Encoding", "gzip, br")
                .uri(URI.create("http://127.0.0.1:" + server.port() + "/api/players")).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals("gzip", response.headers().firstValue("Content-Encoding").orElse(null));
        assertTrue(new String(new java.util.zip.GZIPInputStream(response.body()).readAllBytes()).contains("name-aaa"));
    }

    String link(String uuid) throws Exception {
        String token = Tokens.random();
        assertEquals(204, ingest("/api/ingest/claim", new ClaimLink(Tokens.hash(token), uuid, "name-" + uuid)));
        return token;
    }

    int signIn(String name, String password) throws Exception {
        return post("/api/login", Map.of("username", name, "password", password)).statusCode();
    }

    @Test void aClaimLinkCanResetThePasswordOfTheLinkedAccount() throws Exception {
        twoPlayers();
        String old = register("forgetful");
        claim(old, "aaa");
        String token = link("aaa");
        assertTrue(post("/api/claim/info", Map.of("token", token)).body().contains("forgetful"));
        // A rejected password must not use up the link.
        assertEquals(400, post("/api/claim/reset", Map.of("token", token, "password", "short")).statusCode());
        var reset = post("/api/claim/reset", Map.of("token", token, "password", "brand-new-pass"));
        assertEquals(204, reset.statusCode());
        assertTrue(reset.headers().firstValue("Set-Cookie").isPresent());
        assertEquals(403, signIn("forgetful", "password123"));
        assertEquals(204, signIn("forgetful", "brand-new-pass"));
        assertEquals(401, send(HttpRequest.newBuilder().header("Cookie", old), "/api/players").statusCode());
        assertEquals(410, post("/api/claim/reset", Map.of("token", token, "password", "another-pass")).statusCode());
    }

    @Test void nothingToResetForAPlayerNoAccountHasClaimed() throws Exception {
        String token = link("aaa");
        assertEquals(409, post("/api/claim/reset", Map.of("token", token, "password", "brand-new-pass")).statusCode());
    }

    @Test void claimLinkShowsTheNameAndWorksOnce() throws Exception {
        String token = Tokens.random();
        ingest("/api/ingest/claim", new ClaimLink(Tokens.hash(token), "aaa", "Steve"));
        assertTrue(post("/api/claim/info", Map.of("token", token)).body().contains("Steve"));
        assertEquals(401, post("/api/claim", Map.of("token", token)).statusCode());
        assertEquals(204, post("/api/claim", Map.of("token", token), "Cookie", register("one")).statusCode());
        assertEquals(410, post("/api/claim", Map.of("token", token), "Cookie", register("two")).statusCode());
    }

    @Test void signInSignOutAndBadPassword() throws Exception {
        String cookie = register("someone");
        assertEquals(403, post("/api/login", Map.of("username", "someone", "password", "nope-nope")).statusCode());
        assertEquals(204, post("/api/login", Map.of("username", "someone", "password", "password123")).statusCode());
        assertEquals(204, post("/api/logout", Map.of(), "Cookie", cookie).statusCode());
        assertEquals(401, send(HttpRequest.newBuilder().header("Cookie", cookie), "/api/players").statusCode());
    }

    @Test void plainFormPostsAreRefused() throws Exception {
        var form = HttpRequest.newBuilder().header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"abc\",\"password\":\"password123\"}"));
        assertEquals(415, send(form, "/api/register").statusCode());
    }

    @Test void mapNeedsAClaimedAccount() throws Exception {
        twoPlayers();
        ingest("/api/ingest/map", new MapUpdate(List.of(MapStoreTest.chunk(0, 0, 0xffff0000, "aaa"))));
        assertEquals(401, send(HttpRequest.newBuilder(), "/map/world/0/0.png").statusCode());
        String cookie = register("mapper");
        assertEquals(404, send(HttpRequest.newBuilder().header("Cookie", cookie), "/map/world/0/0.png").statusCode());
        claim(cookie, "aaa");
        assertEquals(200, send(HttpRequest.newBuilder().header("Cookie", cookie), "/map/world/0/0.png").statusCode());
    }

    @Test void iconsNeedSignInAndStayInTheirFolder() throws Exception {
        Files.createDirectories(dir.resolve("icons"));
        Files.writeString(dir.resolve("icons/stone.png"), "png");
        assertEquals(401, send(HttpRequest.newBuilder(), "/icons/stone.png").statusCode());
        String cookie = register("icons");
        var signedIn = HttpRequest.newBuilder().header("Cookie", cookie);
        assertEquals(200, send(signedIn, "/icons/stone.png").statusCode());
        assertEquals(404, send(signedIn, "/icons/..%2Fp.json").statusCode());
    }

    @Test void waitingViewerIsAnsweredByTheNextUpdate() throws Exception {
        twoPlayers();
        String cookie = register("waiter");
        claim(cookie, "aaa");
        long version = new Gson().fromJson(players(cookie), com.google.gson.JsonObject.class).get("version").getAsLong();
        var request = HttpRequest.newBuilder().header("Cookie", cookie)
                .uri(URI.create("http://127.0.0.1:" + server.port() + "/api/players?after=" + version)).build();
        var waiting = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        Thread.sleep(300);
        assertFalse(waiting.isDone());
        twoPlayers();
        assertEquals(200, waiting.get(2, java.util.concurrent.TimeUnit.SECONDS).statusCode());
    }

    @Test void servesThePageAndNothingElse() throws Exception {
        assertEquals(200, send(HttpRequest.newBuilder(), "/").statusCode());
        assertEquals(200, send(HttpRequest.newBuilder(), "/claim").statusCode());
        assertEquals(404, send(HttpRequest.newBuilder(), "/../Main.class").statusCode());
    }
}
