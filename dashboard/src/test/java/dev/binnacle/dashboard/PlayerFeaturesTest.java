package dev.binnacle.dashboard;

import static dev.binnacle.dashboard.Fixtures.player;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.binnacle.protocol.MapUpdate;
import dev.binnacle.protocol.PlayerState;
import dev.binnacle.protocol.Update;
import java.io.ByteArrayInputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Leaderboards, the shared map and public profiles, over HTTP. */
class PlayerFeaturesTest extends ServerFixture {
    static PlayerState withStats(String uuid, Map<String, Long> stats) {
        var p = player(uuid, false);
        return new PlayerState(p.uuid(), p.name(), true, false, 0, p.world(), p.x(), p.y(), p.z(), p.biome(),
                p.health(), p.maxHealth(), p.food(), p.level(), p.xpProgress(), p.gameMode(), p.ping(),
                p.effects(), p.inventory(), p.armor(), p.offhand(), p.enderChest(), stats);
    }

    void stats() throws Exception {
        ingest("/api/ingest/update", new Update(true, List.of(
                withStats("aaa", Map.of("play-time", 100L, "walk-distance", 5L, "sprint-distance", 7L, "fall-distance", 900L)),
                withStats("bbb", Map.of("play-time", 300L, "walk-distance", 1L)))));
    }

    String claimed(String account, String uuid) throws Exception {
        String cookie = register(account);
        claim(cookie, uuid);
        return cookie;
    }

    HttpResponse<String> get(String path, String cookie) throws Exception {
        var request = HttpRequest.newBuilder();
        if (cookie != null) request.header("Cookie", cookie);
        return send(request, path);
    }

    void choose(String cookie, boolean hide, boolean share, boolean profile) throws Exception {
        var choices = Map.of("hideFromLeaderboards", hide, "shareMap", share, "publicProfile", profile);
        assertEquals(204, post("/api/settings", choices, "Cookie", cookie).statusCode());
    }

    List<String> board(String cookie, String key) throws Exception {
        var body = new Gson().fromJson(get("/api/leaderboards", cookie).body(), JsonObject.class);
        for (var board : body.getAsJsonArray("boards")) {
            if (!board.getAsJsonObject().get("key").getAsString().equals(key)) continue;
            return board.getAsJsonObject().getAsJsonArray("entries").asList().stream()
                    .map(e -> e.getAsJsonObject().get("name").getAsString() + "=" + e.getAsJsonObject().get("value").getAsLong())
                    .toList();
        }
        return List.of();
    }

    @Test void leaderboardsRankPlayersAndAddUpDistanceWithoutFalling() throws Exception {
        stats();
        String cookie = claimed("ranker", "aaa");
        assertEquals(List.of("name-bbb=300", "name-aaa=100"), board(cookie, "play-time"));
        assertEquals(List.of("name-aaa=12", "name-bbb=1"), board(cookie, "distance"));
    }

    @Test void leaderboardsNeedAClaimedAccount() throws Exception {
        stats();
        assertEquals(401, get("/api/leaderboards", null).statusCode());
        assertEquals(403, get("/api/leaderboards", register("stranger")).statusCode());
    }

    @Test void optingOutLeavesTheLeaderboards() throws Exception {
        stats();
        String cookie = claimed("shy", "bbb");
        choose(cookie, true, false, false);
        assertEquals(List.of("name-aaa=100"), board(cookie, "play-time"));
        assertTrue(get("/api/settings", cookie).body().contains("\"hideFromLeaderboards\":true"));
    }

    @Test void settingsNeedAClaimedAccountAndAJsonPost() throws Exception {
        assertEquals(401, post("/api/settings", Map.of()).statusCode());
        assertEquals(403, post("/api/settings", Map.of(), "Cookie", register("unlinked")).statusCode());
        var form = HttpRequest.newBuilder().header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
        assertEquals(415, send(form, "/api/settings").statusCode());
    }

    @Test void aProfileIsPublicOnlyWhenItsOwnerSaysSo() throws Exception {
        stats();
        String cookie = claimed("show", "aaa");
        assertEquals(404, get("/api/profile/name-aaa", null).statusCode());
        choose(cookie, false, false, true);
        var response = get("/api/profile/NAME-AAA", null);
        assertEquals(200, response.statusCode());
        var profile = new Gson().fromJson(response.body(), JsonObject.class);
        // Only the name and the stats: no position, inventory or online state.
        assertEquals(java.util.Set.of("name", "stats"), profile.keySet());
        assertEquals(100, profile.getAsJsonObject("stats").get("play-time").getAsLong());
        assertEquals(200, get("/player/name-aaa", null).statusCode());
    }

    /** Which of the two chunks at (0,0) and (1,0) the tile shows. */
    String visible(String path, String cookie) throws Exception {
        var response = send(HttpRequest.newBuilder().header("Cookie", cookie), path);
        assertEquals(200, response.statusCode());
        var bytes = http.send(HttpRequest.newBuilder().header("Cookie", cookie)
                .uri(java.net.URI.create("http://127.0.0.1:" + server.port() + path)).build(),
                HttpResponse.BodyHandlers.ofByteArray()).body();
        var image = ImageIO.read(new ByteArrayInputStream(bytes));
        return (image.getRGB(0, 0) != 0 ? "first " : "") + (image.getRGB(16, 0) != 0 ? "second" : "");
    }

    @Test void theSharedMapAddsOnlyWhatSharersHaveExplored() throws Exception {
        stats();
        ingest("/api/ingest/map", new MapUpdate(List.of(
                MapStoreTest.chunk(0, 0, 0xffff0000, "aaa"), MapStoreTest.chunk(1, 0, 0xff00ff00, "bbb"))));
        String mine = claimed("myself", "aaa");
        String other = claimed("them", "bbb");
        assertEquals("first ", visible("/map/world/0/0.png?shared=1", mine));
        choose(other, false, true, false);
        assertEquals("first second", visible("/map/world/0/0.png?shared=1", mine));
        assertEquals("first ", visible("/map/world/0/0.png", mine));
    }
}
