package dev.binnacle.plugin;

import static org.junit.jupiter.api.Assertions.*;

import dev.binnacle.dashboard.Auth;
import dev.binnacle.dashboard.DashboardServer;
import dev.binnacle.dashboard.PlayerStore;
import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.Tokens;
import dev.binnacle.protocol.Update;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublisherTest {
    static final String SECRET = "test-secret-0123456789";
    @TempDir Path dir;

    Publisher publisher(String url, String secret) {
        return new Publisher(url, secret, Logger.getLogger("test"));
    }

    @Test void deliversToARealDashboardAndReportsFailure() throws Exception {
        var auth = new Auth();
        var server = new DashboardServer(new InetSocketAddress("127.0.0.1", 0), SECRET,
                new PlayerStore(dir.resolve("p.json")), auth, new dev.binnacle.dashboard.Accounts(dir.resolve("a.json")),
                new dev.binnacle.dashboard.MapStore(dir.resolve("map")), false, null, false, new dev.binnacle.dashboard.Preferences(dir.resolve("prefs.json")));
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.port() + "/";
            var link = new ClaimLink(Tokens.hash("t"), "a", "Steve");
            assertTrue(publisher(url, SECRET).claim(link).get(5, TimeUnit.SECONDS));
            assertNotNull(auth.take("t", System.currentTimeMillis()));
            assertFalse(publisher(url, "wrong-secret-000000").update(new Update(true, List.of())).get(5, TimeUnit.SECONDS));
        } finally {
            server.stop();
        }
    }

    @Test void unreachableDashboardIsNotAnError() throws Exception {
        assertFalse(publisher("http://127.0.0.1:1", SECRET).update(new Update(true, List.of())).get(10, TimeUnit.SECONDS));
    }
}
