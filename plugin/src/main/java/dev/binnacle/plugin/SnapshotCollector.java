package dev.binnacle.plugin;

import dev.binnacle.protocol.Effect;
import dev.binnacle.protocol.Item;
import dev.binnacle.protocol.PlayerState;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

/** Reads a player's state. Must be called on the server's main thread. */
final class SnapshotCollector {
    static final String VIEW_ALL = "binnacle.viewall";

    private final Stats stats;

    SnapshotCollector(Stats stats) {
        this.stats = stats;
    }

    PlayerState collect(Player p) {
        return collect(p, false);
    }

    /** leaving makes every stat current, since this is the last the dashboard hears of the player. */
    PlayerState collect(Player p, boolean leaving) {
        Location at = p.getLocation();
        var maxHealth = p.getAttribute(Attribute.MAX_HEALTH);
        List<Effect> effects = p.getActivePotionEffects().stream()
                .map(e -> new Effect(e.getType().getKey().getKey(), e.getAmplifier() + 1,
                        e.isInfinite() ? -1 : e.getDuration() / 20))
                .toList();
        ItemStack[] armor = p.getInventory().getArmorContents();
        return new PlayerState(
                p.getUniqueId().toString(), p.getName(), true, p.hasPermission(VIEW_ALL),
                System.currentTimeMillis(),
                at.getWorld().getName(), at.getX(), at.getY(), at.getZ(),
                at.getBlock().getBiome().getKey().getKey(),
                p.getHealth(), maxHealth == null ? 20 : maxHealth.getValue(), p.getFoodLevel(),
                p.getLevel(), p.getExp(), p.getGameMode().name(), p.getPing(), effects,
                items(p.getInventory().getStorageContents()), items(armor),
                item(0, p.getInventory().getItemInOffHand()), items(p.getEnderChest().getContents()),
                stats.collect(p, System.currentTimeMillis(), leaving));
    }

    private List<Item> items(ItemStack[] stacks) {
        List<Item> result = new ArrayList<>();
        for (int slot = 0; slot < stacks.length; slot++) {
            Item item = item(slot, stacks[slot]);
            if (item != null) result.add(item);
        }
        return result;
    }

    private Item item(int slot, ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return null;
        ItemMeta meta = stack.getItemMeta();
        String name = meta != null && meta.hasDisplayName()
                ? PlainTextComponentSerializer.plainText().serialize(meta.displayName())
                : null;
        int damage = meta instanceof Damageable d ? d.getDamage() : 0;
        List<String> enchants = stack.getEnchantments().entrySet().stream()
                .map(e -> e.getKey().getKey().getKey() + " " + e.getValue())
                .sorted()
                .toList();
        return new Item(slot, stack.getType().getKey().getKey(), name, stack.getAmount(), damage,
                stack.getType().getMaxDurability(), enchants);
    }
}
