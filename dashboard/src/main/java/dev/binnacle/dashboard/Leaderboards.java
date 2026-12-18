package dev.binnacle.dashboard;

import dev.binnacle.protocol.PlayerState;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/** The top players for a few stats. A stat the server does not track has no board. */
final class Leaderboards {
    private static final int TOP = 10;

    record Entry(String uuid, String name, long value) {}

    record Board(String key, List<Entry> entries) {}

    private static final List<String> STATS = List.of("play-time", "blocks-mined", "blocks-placed", "mob-kills",
            "player-kills", "distance", "items-crafted", "fish-caught");

    static List<Board> of(List<PlayerState> players, Predicate<String> listed) {
        List<PlayerState> shown = players.stream().filter(p -> p.stats() != null && listed.test(p.uuid())).toList();
        return STATS.stream().map(key -> board(key, shown)).filter(b -> !b.entries().isEmpty()).toList();
    }

    private static Board board(String key, List<PlayerState> players) {
        ToLongFunction<PlayerState> value = key.equals("distance")
                ? p -> travelled(p.stats())
                : p -> p.stats().getOrDefault(key, 0L);
        return new Board(key, players.stream()
                .map(p -> new Entry(p.uuid(), p.name(), value.applyAsLong(p)))
                .filter(e -> e.value() > 0)
                .sorted(Comparator.comparingLong(Entry::value).reversed().thenComparing(Entry::name))
                .limit(TOP)
                .toList());
    }

    // Falling is not travelling.
    private static long travelled(Map<String, Long> stats) {
        return stats.entrySet().stream()
                .filter(e -> e.getKey().endsWith("-distance") && !e.getKey().equals("fall-distance"))
                .mapToLong(Map.Entry::getValue).sum();
    }
}
