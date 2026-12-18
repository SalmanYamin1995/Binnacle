package dev.binnacle.dashboard;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Each player's privacy choices. Kept by player, so they stay when another account claims the player. */
public final class Preferences {
    /** Players are on the leaderboards until they opt out. Sharing and profiles are opt in. */
    public record Choices(boolean hideFromLeaderboards, boolean shareMap, boolean publicProfile) {}

    private static final Choices DEFAULTS = new Choices(false, false, false);

    private final Path file;
    private final Gson gson = new Gson();
    private final Map<String, Choices> choices = new HashMap<>();

    public Preferences(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            // Unreadable choices stop the start-up: carrying on would publish what people had hidden.
            Map<String, Choices> saved = gson.fromJson(Files.readString(file),
                    new TypeToken<Map<String, Choices>>() {}.getType());
            if (saved != null) choices.putAll(saved);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized Choices get(String uuid) {
        return choices.getOrDefault(uuid, DEFAULTS);
    }

    public synchronized void set(String uuid, Choices chosen) {
        choices.put(uuid, chosen);
        Files2.replace(file, gson.toJson(choices).getBytes(StandardCharsets.UTF_8));
    }

    /** Players who share the terrain they have explored. */
    public synchronized Set<String> sharers() {
        return choices.entrySet().stream().filter(e -> e.getValue().shareMap())
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }
}
