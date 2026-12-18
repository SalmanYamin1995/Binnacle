package dev.binnacle.dashboard;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class Main {
    public static void main(String[] args) throws Exception {
        String secret = env("BINNACLE_SECRET", "").strip();
        if (secret.length() < 16) {
            System.err.println("Set BINNACLE_SECRET to at least 16 characters (the same value as in the plugin).");
            System.exit(1);
        }
        Path data = Path.of(env("BINNACLE_DATA", "data/players.json"));
        var store = new PlayerStore(data);
        Path icons = Path.of(env("BINNACLE_ICONS", data.resolveSibling("icons").toString()));
        var accounts = new Accounts(data.resolveSibling("accounts.json"));
        var maps = new MapStore(data.resolveSibling("map"));
        var server = new DashboardServer(
                new InetSocketAddress(env("BINNACLE_BIND", "0.0.0.0"), Integer.parseInt(env("PORT", "8080"))),
                secret, store, new Auth(), accounts, maps, Boolean.parseBoolean(env("BINNACLE_SECURE_COOKIE", "false")), icons,
                Boolean.parseBoolean(env("BINNACLE_TRUST_PROXY", "false")),
                new Preferences(data.resolveSibling("preferences.json")));
        Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay(() -> {
            try {
                store.save();
                maps.save();
            } catch (RuntimeException e) {
                System.err.println("Could not save player data: " + e.getMessage());
            }
        }, 10, 10, TimeUnit.SECONDS);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            store.save();
            maps.save();
        }));
        server.start();
        System.out.println("Binnacle dashboard listening on port " + server.port());
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
