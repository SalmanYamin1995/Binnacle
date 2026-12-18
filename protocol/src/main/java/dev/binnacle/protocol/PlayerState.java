package dev.binnacle.protocol;

import java.util.List;
import java.util.Map;

public record PlayerState(
        String uuid, String name, boolean online, boolean admin, long lastSeen,
        String world, double x, double y, double z, String biome,
        double health, double maxHealth, int food, int level, double xpProgress,
        String gameMode, int ping, List<Effect> effects,
        List<Item> inventory, List<Item> armor, Item offhand, List<Item> enderChest,
        Map<String, Long> stats) {

    public PlayerState offline(long at) {
        return new PlayerState(uuid, name, false, admin, at, world, x, y, z, biome, health, maxHealth, food,
                level, xpProgress, gameMode, 0, effects, inventory, armor, offhand, enderChest, stats);
    }
}
