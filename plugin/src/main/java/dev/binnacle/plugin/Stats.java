package dev.binnacle.plugin;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToLongBiFunction;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;

/**
 * Reads the counters the server already keeps for each player, so history from before the plugin was
 * installed is included. Must be called on the server's main thread.
 */
final class Stats {
    /** Totals over every block or item are much slower to read, so they are refreshed this often. */
    static final long TOTALS_MILLIS = 60_000;

    private record Cached(long at, Map<String, Long> values) {}

    private final Map<String, ToLongBiFunction<Player, Long>> simple = new LinkedHashMap<>();
    private final Map<String, ToLongBiFunction<Player, Long>> totals = new LinkedHashMap<>();
    private final Map<UUID, Cached> cache = new HashMap<>();

    /** enabled is asked once per stat. blocks and items are what the totals are added up over. */
    Stats(Predicate<String> enabled, List<Material> blocks, List<Material> items) {
        // General
        add("play-time", Statistic.PLAY_ONE_MINUTE); // counted in ticks, despite the name
        simple.put("first-joined", (p, now) -> p.getFirstPlayed());
        add("time-since-death", Statistic.TIME_SINCE_DEATH);
        add("time-since-rest", Statistic.TIME_SINCE_REST);
        add("jumps", Statistic.JUMP);
        // Combat
        add("deaths", Statistic.DEATHS);
        add("player-kills", Statistic.PLAYER_KILLS);
        add("mob-kills", Statistic.MOB_KILLS);
        add("damage-dealt", Statistic.DAMAGE_DEALT);
        add("damage-taken", Statistic.DAMAGE_TAKEN);
        add("damage-blocked", Statistic.DAMAGE_BLOCKED_BY_SHIELD);
        add("damage-absorbed", Statistic.DAMAGE_ABSORBED);
        add("damage-resisted", Statistic.DAMAGE_RESISTED);
        add("targets-hit", Statistic.TARGET_HIT);
        add("raids-triggered", Statistic.RAID_TRIGGER);
        add("raids-won", Statistic.RAID_WIN);
        // Travel
        add("walk-distance", Statistic.WALK_ONE_CM);
        add("sprint-distance", Statistic.SPRINT_ONE_CM);
        add("crouch-distance", Statistic.CROUCH_ONE_CM);
        add("swim-distance", Statistic.SWIM_ONE_CM);
        add("walk-on-water-distance", Statistic.WALK_ON_WATER_ONE_CM);
        add("walk-under-water-distance", Statistic.WALK_UNDER_WATER_ONE_CM);
        add("climb-distance", Statistic.CLIMB_ONE_CM);
        add("fall-distance", Statistic.FALL_ONE_CM);
        add("fly-distance", Statistic.FLY_ONE_CM);
        add("elytra-distance", Statistic.AVIATE_ONE_CM);
        add("boat-distance", Statistic.BOAT_ONE_CM);
        add("minecart-distance", Statistic.MINECART_ONE_CM);
        add("horse-distance", Statistic.HORSE_ONE_CM);
        add("pig-distance", Statistic.PIG_ONE_CM);
        add("strider-distance", Statistic.STRIDER_ONE_CM);
        add("happy-ghast-distance", Statistic.HAPPY_GHAST_ONE_CM);
        add("nautilus-distance", Statistic.NAUTILUS_ONE_CM);
        // Blocks and items
        addTotal("blocks-mined", enabled, blocks, (p, m) -> p.getStatistic(Statistic.MINE_BLOCK, m));
        addTotal("blocks-placed", enabled, items.stream().filter(blocks::contains).toList(),
                (p, m) -> p.getStatistic(Statistic.USE_ITEM, m));
        addTotal("items-used", enabled, items.stream().filter(m -> !blocks.contains(m)).toList(),
                (p, m) -> p.getStatistic(Statistic.USE_ITEM, m));
        addTotal("items-crafted", enabled, items, (p, m) -> p.getStatistic(Statistic.CRAFT_ITEM, m));
        addTotal("items-broken", enabled, items, (p, m) -> p.getStatistic(Statistic.BREAK_ITEM, m));
        addTotal("items-picked-up", enabled, items, (p, m) -> p.getStatistic(Statistic.PICKUP, m));
        addTotal("items-dropped", enabled, items, (p, m) -> p.getStatistic(Statistic.DROP, m));
        add("items-enchanted", Statistic.ITEM_ENCHANTED);
        add("fish-caught", Statistic.FISH_CAUGHT);
        add("animals-bred", Statistic.ANIMALS_BRED);
        add("cake-slices-eaten", Statistic.CAKE_SLICES_EATEN);
        add("flowers-potted", Statistic.FLOWER_POTTED);
        add("cauldrons-filled", Statistic.CAULDRON_FILLED);
        add("cauldrons-used", Statistic.CAULDRON_USED);
        add("armor-cleaned", Statistic.ARMOR_CLEANED);
        add("banners-cleaned", Statistic.BANNER_CLEANED);
        add("shulker-boxes-cleaned", Statistic.CLEAN_SHULKER_BOX);
        // Interactions
        add("villagers-talked-to", Statistic.TALKED_TO_VILLAGER);
        add("villager-trades", Statistic.TRADED_WITH_VILLAGER);
        add("chests-opened", Statistic.CHEST_OPENED);
        add("trapped-chests-triggered", Statistic.TRAPPED_CHEST_TRIGGERED);
        add("ender-chests-opened", Statistic.ENDERCHEST_OPENED);
        add("shulker-boxes-opened", Statistic.SHULKER_BOX_OPENED);
        add("barrels-opened", Statistic.OPEN_BARREL);
        add("crafting-table-uses", Statistic.CRAFTING_TABLE_INTERACTION);
        add("furnace-uses", Statistic.FURNACE_INTERACTION);
        add("blast-furnace-uses", Statistic.INTERACT_WITH_BLAST_FURNACE);
        add("smoker-uses", Statistic.INTERACT_WITH_SMOKER);
        add("campfire-uses", Statistic.INTERACT_WITH_CAMPFIRE);
        add("anvil-uses", Statistic.INTERACT_WITH_ANVIL);
        add("grindstone-uses", Statistic.INTERACT_WITH_GRINDSTONE);
        add("smithing-table-uses", Statistic.INTERACT_WITH_SMITHING_TABLE);
        add("stonecutter-uses", Statistic.INTERACT_WITH_STONECUTTER);
        add("loom-uses", Statistic.INTERACT_WITH_LOOM);
        add("cartography-table-uses", Statistic.INTERACT_WITH_CARTOGRAPHY_TABLE);
        add("brewing-stand-uses", Statistic.BREWINGSTAND_INTERACTION);
        add("beacon-uses", Statistic.BEACON_INTERACTION);
        add("lectern-uses", Statistic.INTERACT_WITH_LECTERN);
        add("bells-rung", Statistic.BELL_RING);
        add("note-blocks-played", Statistic.NOTEBLOCK_PLAYED);
        add("note-blocks-tuned", Statistic.NOTEBLOCK_TUNED);
        add("music-discs-played", Statistic.RECORD_PLAYED);
        add("dispensers-inspected", Statistic.DISPENSER_INSPECTED);
        add("droppers-inspected", Statistic.DROPPER_INSPECTED);
        add("hoppers-inspected", Statistic.HOPPER_INSPECTED);
        // The totals were filtered as they were added.
        simple.keySet().removeIf(key -> !enabled.test(key));
    }

    private void add(String key, Statistic statistic) {
        simple.put(key, (p, now) -> p.getStatistic(statistic));
    }

    private interface PerMaterial {
        int get(Player p, Material m);
    }

    private void addTotal(String key, Predicate<String> enabled, List<Material> materials, PerMaterial stat) {
        if (!enabled.test(key)) return;
        totals.put(key, (p, now) -> {
            long sum = 0;
            for (Material m : materials) sum += stat.get(p, m);
            return sum;
        });
    }

    /** fresh re-reads the slow totals too, for a player's final snapshot. */
    Map<String, Long> collect(Player p, long now, boolean fresh) {
        Map<String, Long> result = new LinkedHashMap<>();
        simple.forEach((key, stat) -> result.put(key, stat.applyAsLong(p, now)));
        if (totals.isEmpty()) return result;
        Cached cached = cache.get(p.getUniqueId());
        if (fresh || cached == null || now - cached.at() >= TOTALS_MILLIS) {
            Map<String, Long> values = new LinkedHashMap<>();
            totals.forEach((key, stat) -> values.put(key, stat.applyAsLong(p, now)));
            cached = new Cached(now, values);
            cache.put(p.getUniqueId(), cached);
        }
        result.putAll(cached.values());
        return result;
    }
}
