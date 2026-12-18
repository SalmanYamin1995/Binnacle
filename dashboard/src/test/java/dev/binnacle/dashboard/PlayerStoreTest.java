package dev.binnacle.dashboard;

import static dev.binnacle.dashboard.Fixtures.player;
import static org.junit.jupiter.api.Assertions.*;

import dev.binnacle.protocol.Update;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerStoreTest {
    @TempDir Path dir;

    @Test void fullUpdateMarksMissingPlayersOffline() {
        var store = new PlayerStore(dir.resolve("p.json"));
        store.apply(new Update(true, List.of(player("a", false), player("b", false))), 1000);
        store.apply(new Update(true, List.of(player("a", false))), 2000);
        assertTrue(store.get("a", 2000).online());
        assertFalse(store.get("b", 2000).online());
        assertEquals(1000, store.get("b", 2000).lastSeen());
    }

    @Test void partialUpdateLeavesOthersAlone() {
        var store = new PlayerStore(dir.resolve("p.json"));
        store.apply(new Update(true, List.of(player("a", false))), 1000);
        store.apply(new Update(false, List.of(player("b", false))), 2000);
        assertTrue(store.get("a", 2000).online());
    }

    @Test void silentServerMeansEveryoneOffline() {
        var store = new PlayerStore(dir.resolve("p.json"));
        store.apply(new Update(true, List.of(player("a", false))), 1000);
        assertFalse(store.get("a", 1000 + PlayerStore.STALE_MILLIS + 1).online());
    }

    @Test void survivesRestart() throws Exception {
        var file = dir.resolve("sub/p.json");
        var store = new PlayerStore(file);
        store.apply(new Update(true, List.of(player("a", false))), 1000);
        store.save();
        assertEquals("name-a", new PlayerStore(file).get("a", 1000).name());
    }

    @Test void corruptFileIsSetAsideNotFatal() throws Exception {
        var file = dir.resolve("p.json");
        Files.writeString(file, "{not json");
        var store = new PlayerStore(file);
        assertTrue(store.all(0).isEmpty());
        assertTrue(Files.exists(dir.resolve("p.json.bad")));
    }
}
