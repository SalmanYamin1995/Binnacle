package dev.binnacle.dashboard;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dev.binnacle.protocol.PlayerState;
import dev.binnacle.protocol.Update;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Last known state of every player, saved to a JSON file. */
public final class PlayerStore {
    /** With no update for this long, the game server is treated as gone. */
    public static final long STALE_MILLIS = 15_000;

    private final Map<String, PlayerState> players = new LinkedHashMap<>();
    private final Gson gson = new Gson();
    private final Path file;
    private long lastUpdate;
    private boolean dirty;
    private long version;
    // Not saved: after a restart, offline ops have no access until the game server reports again.
    private Set<String> operators = Set.of();

    public PlayerStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized void apply(Update update, long now) {
        if (update.full()) {
            var present = update.players().stream().map(PlayerState::uuid).collect(Collectors.toSet());
            players.replaceAll((id, p) -> p.online() && !present.contains(id) ? p.offline(p.lastSeen()) : p);
        }
        for (PlayerState p : update.players()) {
            players.put(p.uuid(), p.online() ? seen(p, now) : p);
        }
        if (update.operators() != null) operators = Set.copyOf(update.operators());
        lastUpdate = now;
        dirty = true;
        version++;
        notifyAll();
    }

    /** Goes up with every update applied. */
    public synchronized long version() {
        return version;
    }

    /** Returns once the version is no longer seen, or after millis. */
    public synchronized void awaitChange(long seen, long millis) throws InterruptedException {
        long end = System.nanoTime() + millis * 1_000_000;
        for (long left = millis * 1_000_000; version == seen && left > 0; left = end - System.nanoTime()) {
            java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(this, left);
        }
    }

    public synchronized boolean stale(long now) {
        return now - lastUpdate > STALE_MILLIS;
    }

    public synchronized PlayerState get(String uuid, long now) {
        PlayerState p = players.get(uuid);
        return p == null || !p.online() || !stale(now) ? p : p.offline(p.lastSeen());
    }

    /** An online player's own permission decides; an offline one has to still be an operator. */
    public synchronized boolean admin(String uuid, long now) {
        PlayerState p = get(uuid, now);
        return p != null && (p.online() ? p.admin() : operators.contains(uuid));
    }

    public synchronized List<PlayerState> all(long now) {
        return players.keySet().stream().map(id -> get(id, now)).toList();
    }

    public synchronized void save() {
        if (!dirty) return;
        try {
            Path parent = file.toAbsolutePath().getParent();
            Files.createDirectories(parent);
            Path temp = Files.createTempFile(parent, "players", ".tmp");
            Files.writeString(temp, gson.toJson(players.values()));
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Times come from the dashboard's clock, so a skewed game server clock does not matter.
    private static PlayerState seen(PlayerState p, long now) {
        return new PlayerState(p.uuid(), p.name(), true, p.admin(), now, p.world(), p.x(), p.y(), p.z(),
                p.biome(), p.health(), p.maxHealth(), p.food(), p.level(), p.xpProgress(), p.gameMode(),
                p.ping(), p.effects(), p.inventory(), p.armor(), p.offhand(), p.enderChest(), p.stats());
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            PlayerState[] saved = gson.fromJson(Files.readString(file), PlayerState[].class);
            if (saved != null) {
                for (PlayerState p : saved) players.put(p.uuid(), p);
            }
        } catch (JsonParseException e) {
            players.clear();
            Path aside = file.resolveSibling(file.getFileName() + ".bad");
            System.err.println("Unreadable " + file + ", moving it to " + aside);
            try {
                Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException io) {
                throw new UncheckedIOException(io);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
