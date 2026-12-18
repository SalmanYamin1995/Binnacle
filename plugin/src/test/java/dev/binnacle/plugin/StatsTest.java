package dev.binnacle.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class StatsTest {
    private final AtomicInteger counter = new AtomicInteger(5);
    private final UUID id = UUID.randomUUID();

    /** Every counter reads the same number. */
    private final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
            new Class<?>[] {Player.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getStatistic" -> counter.get();
                case "getUniqueId" -> id;
                case "getFirstPlayed" -> 1234L;
                default -> throw new UnsupportedOperationException(method.getName());
            });

    private static Stats stats(java.util.function.Predicate<String> enabled) {
        return new Stats(enabled, List.of(Material.STONE, Material.DIRT), List.of(Material.STONE, Material.STICK));
    }

    @Test
    void theDefaultConfigListsEveryStatAsTracked() {
        var config = YamlConfiguration.loadConfiguration(new InputStreamReader(
                StatsTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        var section = config.getConfigurationSection("stats");

        assertEquals(stats(key -> true).collect(player, 0, false).keySet(), section.getKeys(false));
        assertTrue(section.getKeys(false).stream().allMatch(section::getBoolean));
    }

    @Test
    void aDisabledStatIsNotSent() {
        var result = stats(key -> !key.equals("deaths") && !key.equals("blocks-mined")).collect(player, 0, false);

        assertFalse(result.containsKey("deaths"));
        assertFalse(result.containsKey("blocks-mined"));
        assertEquals(5, result.get("mob-kills"));
    }

    @Test
    void totalsAddUpTheRightMaterials() {
        var result = stats(key -> true).collect(player, 0, false);

        assertEquals(10, result.get("blocks-mined"));   // stone, dirt
        assertEquals(5, result.get("blocks-placed"));   // stone
        assertEquals(5, result.get("items-used"));      // stick
        assertEquals(10, result.get("items-crafted"));  // stone, stick
        assertEquals(1234, result.get("first-joined"));
    }

    @Test
    void totalsAreReusedUntilTheyAgeOrThePlayerLeaves() {
        var stats = stats(key -> true);
        stats.collect(player, 0, false);
        counter.set(7);

        var soon = stats.collect(player, Stats.TOTALS_MILLIS - 1, false);
        assertEquals(7, soon.get("deaths"));
        assertEquals(10, soon.get("blocks-mined"));
        assertEquals(14, stats.collect(player, Stats.TOTALS_MILLIS, false).get("blocks-mined"));
        counter.set(9);
        assertEquals(18, stats.collect(player, Stats.TOTALS_MILLIS + 1, true).get("blocks-mined"));
    }
}
