package dev.binnacle.dashboard;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.MapChunk;
import dev.binnacle.protocol.MapUpdate;
import dev.binnacle.protocol.PlayerState;
import dev.binnacle.protocol.Update;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/** The web page, its API, and the endpoints the plugin pushes to. */
public final class DashboardServer {
    private static final int MAX_BODY = 8 * 1024 * 1024;
    private static final String COOKIE = "binnacle";
    private static final String EXPIRED = "That claim link has expired or was used. Run /claim-dashboard again.";
    private static final Pattern TILE = Pattern.compile("/map/([A-Za-z0-9_-]{1,64})/(-?\\d{1,5})/(-?\\d{1,5})\\.png");
    private static final Map<String, String> PAGES = Map.of(
            "/", "text/html", "/claim", "text/html", "/app.js", "text/javascript", "/style.css", "text/css");
    private static final Pattern PLAYER_PAGE = Pattern.compile("/player/[A-Za-z0-9_.-]{1,32}");
    private static final Pattern PROFILE = Pattern.compile("/api/profile/([A-Za-z0-9_.-]{1,32})");

    private record Credentials(String username, String password, String token) {}

    private record ClaimInfo(String name, String account) {}

    private record View(String user, String me, boolean admin, boolean stale, long version, List<PlayerState> players) {}

    /** How long a viewer's request is held when no update arrives. */
    private static final long WAIT_MILLIS = 5_000;
    private static final Pattern AFTER = Pattern.compile("after=(\\d{1,18})");

    private final HttpServer server;
    private final byte[] authorization;
    private final PlayerStore store;
    private final Auth auth;
    private final boolean secureCookie;
    private final boolean trustProxy;
    private final Gson gson = new Gson();
    private final Path icons;
    private final Accounts accounts;
    private final MapStore maps;
    private final Preferences preferences;

    /** icons is a folder of item PNGs that replace the bundled ones, or null. */
    public DashboardServer(InetSocketAddress address, String secret, PlayerStore store, Auth auth,
            Accounts accounts, MapStore maps, boolean secureCookie, Path icons,
            boolean trustProxy, Preferences preferences) throws IOException {
        this.preferences = preferences;
        this.authorization = ("Bearer " + secret).getBytes(StandardCharsets.UTF_8);
        this.store = store;
        this.auth = auth;
        this.accounts = accounts;
        this.maps = maps;
        this.secureCookie = secureCookie;
        this.icons = icons;
        this.trustProxy = trustProxy;
        server = HttpServer.create(address, 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
    }

    public void start() { server.start(); }

    public void stop() { server.stop(0); }

    public int port() { return server.getAddress().getPort(); }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            var headers = x.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'");
            headers.set("Referrer-Policy", "no-referrer");
            headers.set("X-Content-Type-Options", "nosniff");
            String path = x.getRequestURI().getPath();
            boolean post = x.getRequestMethod().equals("POST");
            if (post && path.startsWith("/api/ingest/")) ingest(x, path);
            else if (post && path.equals("/api/settings")) saveSettings(x);
            else if (post && path.startsWith("/api/")) account(x, path);
            else if (!x.getRequestMethod().equals("GET")) x.sendResponseHeaders(405, -1);
            else if (path.equals("/api/players")) players(x);
            else if (path.equals("/api/settings")) settings(x);
            else if (path.equals("/api/leaderboards")) leaderboards(x);
            else if (path.startsWith("/api/profile/")) profile(x, path);
            else if (PAGES.containsKey(path) || PLAYER_PAGE.matcher(path).matches()) page(x, path);
            else if (path.matches("/icons/[a-z0-9_]+\\.png")) icon(x, path);
            else if (path.startsWith("/map/")) map(x, path);
            else x.sendResponseHeaders(404, -1);
        }
    }

    private void ingest(HttpExchange x, String path) throws IOException {
        String given = x.getRequestHeaders().getFirst("Authorization");
        if (given == null || !MessageDigest.isEqual(authorization, given.getBytes(StandardCharsets.UTF_8))) {
            x.sendResponseHeaders(401, -1);
            return;
        }
        byte[] body = x.getRequestBody().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            x.sendResponseHeaders(413, -1);
            return;
        }
        String json = new String(body, StandardCharsets.UTF_8);
        long now = System.currentTimeMillis();
        try {
            if (path.equals("/api/ingest/update")) {
                Update update = gson.fromJson(json, Update.class);
                if (update == null || update.players() == null
                        || update.players().stream().anyMatch(p -> p == null || p.uuid() == null)) {
                    throw new JsonParseException("incomplete update");
                }
                store.apply(update, now);
            } else if (path.equals("/api/ingest/claim")) {
                ClaimLink link = gson.fromJson(json, ClaimLink.class);
                if (link == null || link.tokenHash() == null || link.uuid() == null || link.name() == null) {
                    throw new JsonParseException("incomplete claim");
                }
                auth.addClaim(link, now);
            } else if (path.equals("/api/ingest/map")) {
                MapUpdate update = gson.fromJson(json, MapUpdate.class);
                if (update == null || update.chunks() == null || !update.chunks().stream().allMatch(DashboardServer::complete)) {
                    throw new JsonParseException("incomplete map");
                }
                update.chunks().forEach(maps::put);
            } else {
                x.sendResponseHeaders(404, -1);
                return;
            }
        } catch (JsonParseException e) {
            x.sendResponseHeaders(400, -1);
            return;
        }
        x.sendResponseHeaders(204, -1);
    }

    private static boolean complete(MapChunk c) {
        return c != null && c.world() != null && c.viewers() != null && c.colors() != null && c.colors().length == 256;
    }

    // Requiring a JSON content type means another website cannot post here with a visitor's cookie.
    // Returns null once it has answered with an error.
    private <T> T posted(HttpExchange x, Class<T> as) throws IOException {
        String type = x.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.startsWith("application/json")) {
            x.sendResponseHeaders(415, -1);
            return null;
        }
        T body;
        try {
            body = gson.fromJson(new String(x.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8), as);
        } catch (JsonParseException e) {
            body = null;
        }
        if (body == null) x.sendResponseHeaders(400, -1);
        return body;
    }

    /** The player linked to the signed-in account, or null once it has answered with an error. */
    private String linked(HttpExchange x) throws IOException {
        String user = user(x, System.currentTimeMillis());
        String uuid = user == null ? null : accounts.uuidOf(user);
        if (uuid == null) x.sendResponseHeaders(user == null ? 401 : 403, -1);
        return uuid;
    }

    private void settings(HttpExchange x) throws IOException {
        String me = linked(x);
        if (me != null) json(x, preferences.get(me));
    }

    private void saveSettings(HttpExchange x) throws IOException {
        var choices = posted(x, Preferences.Choices.class);
        if (choices == null) return;
        String me = linked(x);
        if (me == null) return;
        preferences.set(me, choices);
        x.sendResponseHeaders(204, -1);
    }

    private void leaderboards(HttpExchange x) throws IOException {
        String me = linked(x);
        if (me == null) return;
        json(x, Map.of("boards", Leaderboards.of(store.all(System.currentTimeMillis()),
                uuid -> !preferences.get(uuid).hideFromLeaderboards())));
    }

    private record Profile(String name, Map<String, Long> stats) {}

    // Open to anyone, so it only ever holds the name and the stats.
    private void profile(HttpExchange x, String path) throws IOException {
        var wanted = PROFILE.matcher(path);
        PlayerState found = !wanted.matches() ? null : store.all(System.currentTimeMillis()).stream()
                .filter(p -> p.name().equalsIgnoreCase(wanted.group(1)) && preferences.get(p.uuid()).publicProfile())
                .findFirst().orElse(null);
        if (found == null) x.sendResponseHeaders(404, -1);
        else json(x, new Profile(found.name(), found.stats() == null ? Map.of() : found.stats()));
    }

    private void account(HttpExchange x, String path) throws IOException {
        Credentials body = posted(x, Credentials.class);
        if (body == null) return;
        long now = System.currentTimeMillis();
        boolean credentials = path.equals("/api/login") || path.equals("/api/register")
                || path.equals("/api/claim/reset");
        if (credentials && !auth.attempt(client(x), now)) {
            fail(x, 429, "Too many attempts. Wait a few minutes.");
            return;
        }
        switch (path) {
            case "/api/register" -> {
                String problem = accounts.register(body.username(), body.password());
                if (problem != null) fail(x, 400, problem);
                else signedIn(x, accounts.verify(body.username(), body.password()), now);
            }
            case "/api/login" -> {
                String user = accounts.verify(body.username(), body.password());
                if (user == null) fail(x, 403, "Wrong username or password.");
                else signedIn(x, user, now);
            }
            case "/api/logout" -> {
                auth.end(session(x));
                cookie(x, "", 0);
                x.sendResponseHeaders(204, -1);
            }
            case "/api/claim/info" -> {
                ClaimLink link = auth.peek(body.token(), now);
                if (link == null) fail(x, 410, EXPIRED);
                else json(x, new ClaimInfo(link.name(), accounts.ownerOf(link.uuid())));
            }
            // A claim link proves control of the player, so it may reset the account linked to them.
            case "/api/claim/reset" -> {
                ClaimLink link = auth.peek(body.token(), now);
                if (link == null) {
                    fail(x, 410, EXPIRED);
                    return;
                }
                String owner = accounts.ownerOf(link.uuid());
                String problem = Accounts.passwordProblem(body.password());
                if (owner == null) fail(x, 409, "No account is linked to this player yet. Create one instead.");
                else if (problem != null) fail(x, 400, problem);
                else if (auth.take(body.token(), now) == null) fail(x, 410, EXPIRED);
                else {
                    accounts.setPassword(owner, body.password());
                    auth.endAll(owner);
                    signedIn(x, owner, now);
                }
            }
            case "/api/claim" -> {
                String user = user(x, now);
                if (user == null) {
                    x.sendResponseHeaders(401, -1);
                    return;
                }
                ClaimLink link = auth.take(body.token(), now);
                if (link == null) {
                    fail(x, 410, EXPIRED);
                    return;
                }
                accounts.claim(user, link.uuid());
                x.sendResponseHeaders(204, -1);
            }
            default -> x.sendResponseHeaders(404, -1);
        }
    }

    // Behind a reverse proxy every connection comes from the proxy, which appends the real address.
    private String client(HttpExchange x) {
        var forwarded = x.getRequestHeaders().get("X-Forwarded-For");
        if (trustProxy && forwarded != null) {
            String last = forwarded.getLast();
            return last.substring(last.lastIndexOf(',') + 1).strip();
        }
        return x.getRemoteAddress().getAddress().getHostAddress();
    }

    private String user(HttpExchange x, long now) {
        String user = auth.user(session(x), now);
        return user != null && accounts.exists(user) ? user : null;
    }

    private void signedIn(HttpExchange x, String user, long now) throws IOException {
        cookie(x, auth.open(user, now), Auth.SESSION_MILLIS / 1000);
        x.sendResponseHeaders(204, -1);
    }

    private void cookie(HttpExchange x, String session, long maxAge) {
        x.getResponseHeaders().set("Set-Cookie", COOKIE + "=" + session + "; Path=/; HttpOnly; SameSite=Lax; Max-Age="
                + maxAge + (secureCookie ? "; Secure" : ""));
    }

    private void json(HttpExchange x, Object value) throws IOException {
        byte[] body = gson.toJson(value).getBytes(StandardCharsets.UTF_8);
        String accepted = x.getRequestHeaders().getFirst("Accept-Encoding");
        if (accepted != null && accepted.contains("gzip")) {
            var packed = new ByteArrayOutputStream();
            try (var gzip = new GZIPOutputStream(packed)) {
                gzip.write(body);
            }
            x.getResponseHeaders().set("Content-Encoding", "gzip");
            body = packed.toByteArray();
        }
        send(x, 200, "application/json", body);
    }

    private void fail(HttpExchange x, int status, String message) throws IOException {
        send(x, status, "text/plain", message.getBytes(StandardCharsets.UTF_8));
    }


    private void map(HttpExchange x, String path) throws IOException {
        long now = System.currentTimeMillis();
        String user = user(x, now);
        if (user == null) {
            x.sendResponseHeaders(401, -1);
            return;
        }
        var parts = TILE.matcher(path);
        String me = accounts.uuidOf(user);
        byte[] png = me == null || !parts.matches() ? null : maps.render(parts.group(1),
                Integer.parseInt(parts.group(2)), Integer.parseInt(parts.group(3)), store.admin(me, now) ? null : explored(x, me));
        if (png == null) x.sendResponseHeaders(404, -1);
        else send(x, 200, "image/png", png);
    }

    // The shared layer adds the terrain of everyone who chose to share theirs.
    private Set<String> explored(HttpExchange x, String me) {
        if (!"shared=1".equals(x.getRequestURI().getQuery())
                && !String.valueOf(x.getRequestURI().getQuery()).startsWith("shared=1&")) return Set.of(me);
        Set<String> viewers = new HashSet<>(preferences.sharers());
        viewers.add(me);
        return viewers;
    }

    // With ?after=version the answer waits for the next update, so viewers see it as soon as it arrives.
    private void players(HttpExchange x) throws IOException {
        String query = x.getRequestURI().getQuery();
        var after = AFTER.matcher(query == null ? "" : query);
        if (after.matches() && user(x, System.currentTimeMillis()) != null) {
            try {
                store.awaitChange(Long.parseLong(after.group(1)), WAIT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // Read after the wait, since the viewer may have signed out during it.
        long now = System.currentTimeMillis();
        String user = user(x, now);
        if (user == null) {
            x.sendResponseHeaders(401, -1);
            return;
        }
        String me = accounts.uuidOf(user);
        long version = store.version(); // read before the players, so no update is skipped
        // Checked on every request, so removing op takes effect at once.
        boolean admin = me != null && store.admin(me, now);
        PlayerState self = me == null ? null : store.get(me, now);
        List<PlayerState> visible = admin ? store.all(now) : self == null ? List.of() : List.of(self);
        json(x, new View(user, me, admin, store.stale(now), version, visible));
    }

    // Signed-in viewers only, so a public dashboard does not hand out game textures to anyone.
    private void icon(HttpExchange x, String path) throws IOException {
        if (user(x, System.currentTimeMillis()) == null) {
            x.sendResponseHeaders(401, -1);
            return;
        }
        String name = path.substring("/icons/".length());
        Path file = icons == null ? null : icons.resolve(name);
        byte[] png = null;
        if (file != null && Files.isRegularFile(file)) {
            png = Files.readAllBytes(file);
        } else {
            try (InputStream bundled = DashboardServer.class.getResourceAsStream("/icons/" + name)) {
                if (bundled != null) png = bundled.readAllBytes();
            }
        }
        if (png == null) {
            x.sendResponseHeaders(404, -1);
            return;
        }
        x.getResponseHeaders().set("Cache-Control", "private, max-age=3600");
        send(x, 200, "image/png", png);
    }

    private static String session(HttpExchange x) {
        for (String header : x.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (String part : header.split(";")) {
                String[] pair = part.strip().split("=", 2);
                if (pair.length == 2 && pair[0].equals(COOKIE)) return pair[1];
            }
        }
        return null;
    }

    private void page(HttpExchange x, String path) throws IOException {
        boolean app = path.equals("/") || path.equals("/claim") || path.startsWith("/player/");
        String name = app ? "index.html" : path.substring(1);
        try (InputStream in = DashboardServer.class.getResourceAsStream("/web/" + name)) {
            if (in == null) x.sendResponseHeaders(404, -1);
            else send(x, 200, app ? "text/html" : PAGES.get(path), in.readAllBytes());
        }
    }

    private static void send(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type.startsWith("image/") ? type : type + "; charset=utf-8");
        x.sendResponseHeaders(status, body.length);
        x.getResponseBody().write(body);
    }
}
