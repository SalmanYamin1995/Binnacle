package dev.binnacle.plugin;

import dev.binnacle.protocol.MapChunk;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.HeightMap;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * Samples the top-down colour of loaded chunks around players, a few at a time on the main thread.
 * It never loads or generates a chunk.
 */
final class TerrainSampler {
    private static final int MAX_RADIUS = 16;
    private static final int PER_RUN = 12;
    private static final long REFRESH_MILLIS = 30_000;

    private record Key(World world, int x, int z) {}

    private final Map<Key, Long> sampled = new HashMap<>(); // chunk and viewer set already sent
    private final Map<Key, List<String>> sentViewers = new HashMap<>();

    List<MapChunk> sample(Iterable<? extends Player> players, long now) {
        Map<Key, List<String>> viewers = new HashMap<>();
        Map<Key, Integer> distance = new HashMap<>();
        for (Player p : players) {
            var at = p.getLocation();
            int px = at.getBlockX() >> 4, pz = at.getBlockZ() >> 4;
            int radius = Math.min(at.getWorld().getViewDistance(), MAX_RADIUS);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    Key key = new Key(at.getWorld(), px + dx, pz + dz);
                    viewers.computeIfAbsent(key, k -> new ArrayList<>()).add(p.getUniqueId().toString());
                    distance.merge(key, dx * dx + dz * dz, Math::min);
                }
            }
        }
        sampled.keySet().retainAll(viewers.keySet());
        sentViewers.keySet().retainAll(viewers.keySet());

        // Due when stale, or when someone new has come near. Never-sampled chunks first, then nearest.
        return viewers.keySet().stream()
                .filter(k -> now - sampled.getOrDefault(k, 0L) > REFRESH_MILLIS
                        || !sentViewers.getOrDefault(k, List.of()).containsAll(viewers.get(k)))
                .filter(k -> k.world().isChunkLoaded(k.x(), k.z()))
                .sorted(Comparator.<Key, Boolean>comparing(sampled::containsKey).thenComparing(distance::get))
                .limit(PER_RUN)
                .map(k -> {
                    sampled.put(k, now);
                    sentViewers.put(k, viewers.get(k));
                    return new MapChunk(k.world().getName(), k.x(), k.z(), colors(k), viewers.get(k));
                })
                .toList();
    }

    /** Forget what was sent, so it goes out again after a failed delivery. */
    void reset() {
        sampled.clear();
        sentViewers.clear();
    }

    private static int[] colors(Key key) {
        World world = key.world();
        int[] out = new int[256];
        for (int x = 0; x < 16; x++) {
            int bx = key.x() * 16 + x;
            // Height of the block just north, for the slope shading in-game maps use.
            int north = world.isChunkLoaded(key.x(), key.z() - 1)
                    ? surface(world, bx, key.z() * 16 - 1).getY() : Integer.MIN_VALUE;
            for (int z = 0; z < 16; z++) {
                Block block = surface(world, bx, key.z() * 16 + z);
                double light = north == Integer.MIN_VALUE || block.getY() == north ? 0.86
                        : block.getY() > north ? 1.0 : 0.71;
                north = block.getY();
                var color = block.getBlockData().getMapColor();
                out[z * 16 + x] = 0xff000000
                        | (int) (color.getRed() * light) << 16
                        | (int) (color.getGreen() * light) << 8
                        | (int) (color.getBlue() * light);
            }
        }
        return out;
    }

    private static Block surface(World world, int x, int z) {
        if (world.getEnvironment() != World.Environment.NETHER) {
            return world.getHighestBlockAt(x, z, HeightMap.WORLD_SURFACE);
        }
        // The Nether has a bedrock roof, so look for the first floor under open air instead.
        boolean air = false;
        for (int y = 100; y > world.getMinHeight(); y--) {
            Block block = world.getBlockAt(x, y, z);
            if (block.getType().isAir()) air = true;
            else if (air) return block;
        }
        return world.getBlockAt(x, 100, z);
    }
}
