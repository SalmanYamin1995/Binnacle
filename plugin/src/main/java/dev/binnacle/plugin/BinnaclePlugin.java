package dev.binnacle.plugin;

import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.MapChunk;
import dev.binnacle.protocol.MapUpdate;
import dev.binnacle.protocol.PlayerState;
import dev.binnacle.protocol.Tokens;
import dev.binnacle.protocol.Update;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class BinnaclePlugin extends JavaPlugin implements Listener {
    private SnapshotCollector collector;
    private final TerrainSampler terrain = new TerrainSampler();
    private Publisher publisher;
    private CompletableFuture<Boolean> mapInFlight = CompletableFuture.completedFuture(true);
    private String publicUrl;
    private CompletableFuture<Boolean> inFlight = CompletableFuture.completedFuture(true);

    @Override
    public void onEnable() {
        saveDefaultConfig();
        List<Material> materials = Arrays.stream(Material.values())
                .filter(m -> !m.name().startsWith("LEGACY_")).toList();
        // A stat missing from config.yml is tracked, so configs from older versions get all of them.
        collector = new SnapshotCollector(new Stats(key -> getConfig().getBoolean("stats." + key, true),
                materials.stream().filter(m -> m.isBlock() && !m.isAir()).toList(),
                materials.stream().filter(m -> m.isItem() && !m.isAir()).toList()));
        String url = getConfig().getString("dashboard-url", "").strip();
        String secret = getConfig().getString("secret", "").strip();
        if (url.isEmpty() || secret.length() < 16) {
            getLogger().warning("Set dashboard-url and a secret of 16+ characters in config.yml, then restart.");
            return;
        }
        try {
            publisher = new Publisher(url, secret, getLogger());
            java.net.URI.create(url).toURL();
        } catch (Exception e) {
            publisher = null;
            getLogger().warning("dashboard-url is not a valid address: " + url);
            return;
        }
        publicUrl = getConfig().getString("public-url", "").strip();
        if (publicUrl.isEmpty()) publicUrl = url;
        publicUrl = publicUrl.replaceAll("/+$", "");

        getServer().getPluginManager().registerEvents(this, this);
        long ticks = Math.max(1, getConfig().getInt("update-ticks", 20));
        getServer().getScheduler().runTaskTimer(this, this::publishAll, 20L, ticks);
        getServer().getScheduler().runTaskTimer(this, this::publishMap, 40L, 10L);
    }

    private void publishAll() {
        if (!inFlight.isDone()) return; // a slow dashboard must not pile up requests
        List<PlayerState> players = getServer().getOnlinePlayers().stream().map(p -> collector.collect(p)).toList();
        List<String> operators = getServer().getOperators().stream().map(o -> o.getUniqueId().toString()).toList();
        inFlight = publisher.update(new Update(true, players, operators));
    }

    private void publishMap() {
        if (!mapInFlight.isDone()) return;
        if (!mapInFlight.getNow(true)) terrain.reset();
        List<MapChunk> chunks = terrain.sample(getServer().getOnlinePlayers(), System.currentTimeMillis());
        mapInFlight = chunks.isEmpty()
                ? CompletableFuture.completedFuture(true)
                : publisher.map(new MapUpdate(chunks));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        String notice = getConfig().getString("join-notice");
        if (notice != null && !notice.isBlank()) {
            event.getPlayer().sendMessage(Component.text(notice, NamedTextColor.GRAY));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        PlayerState last = collector.collect(event.getPlayer(), true).offline(System.currentTimeMillis());
        publisher.update(new Update(false, List.of(last)));
    }

    @Override
    public void onDisable() {
        if (publisher == null) return;
        long now = System.currentTimeMillis();
        List<PlayerState> players = getServer().getOnlinePlayers().stream()
                .map(p -> collector.collect(p, true).offline(now)).toList();
        publisher.update(new Update(false, players)).completeOnTimeout(false, 3, TimeUnit.SECONDS).join();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can request a dashboard link.");
            return true;
        }
        if (publisher == null) {
            sender.sendMessage(Component.text("The dashboard is not configured yet.", NamedTextColor.RED));
            return true;
        }
        if (command.getName().equalsIgnoreCase("dashboard")) {
            player.sendMessage(Component.text("[Open the dashboard] ", NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.openUrl(publicUrl + "/"))
                    .append(Component.text("New here? Run /claim-dashboard.", NamedTextColor.GRAY)));
            return true;
        }
        UUID id = player.getUniqueId();
        String token = Tokens.random();
        // Send the player's state first so the dashboard has something to show once claimed.
        publisher.update(new Update(false, List.of(collector.collect(player))))
                .thenCompose(ok -> ok
                        ? publisher.claim(new ClaimLink(Tokens.hash(token), id.toString(), player.getName()))
                        : CompletableFuture.completedFuture(false))
                .thenAccept(ok -> getServer().getScheduler().runTask(this, () -> reply(id, ok, token)));
        return true;
    }

    private void reply(UUID id, boolean ok, String token) {
        Player player = getServer().getPlayer(id);
        if (player == null) return;
        if (!ok) {
            player.sendMessage(Component.text("The dashboard is unreachable. Try again shortly.", NamedTextColor.RED));
            return;
        }
        // The token sits after #, so it never reaches server or proxy logs.
        player.sendMessage(Component.text("[Claim your dashboard] ", NamedTextColor.AQUA)
                .clickEvent(ClickEvent.openUrl(publicUrl + "/claim#" + token))
                .append(Component.text("Works once, for 10 minutes. Don't share it.", NamedTextColor.GRAY)));
    }
}
