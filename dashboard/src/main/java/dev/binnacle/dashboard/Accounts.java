package dev.binnacle.dashboard;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Web accounts and which Minecraft player each one has claimed. */
public final class Accounts {
    private static final int ITERATIONS = 600_000;

    private record Account(String salt, String hash, String uuid) {}

    private static final class Saved {
        Map<String, Account> accounts = new LinkedHashMap<>();
    }

    private final Path file;
    private final Gson gson = new Gson();
    private final Saved saved;

    public Accounts(Path file) {
        this.file = file;
        try {
            // Unreadable accounts stop the start-up: carrying on would overwrite them.
            Saved read = Files.exists(file) ? gson.fromJson(Files.readString(file), Saved.class) : null;
            saved = read == null ? new Saved() : read;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns null on success, otherwise what is wrong. */
    public String register(String username, String password) {
        if (username == null || !username.matches("[A-Za-z0-9_]{3,20}")) {
            return "Usernames are 3 to 20 letters, numbers or underscores.";
        }
        String problem = passwordProblem(password);
        if (problem != null) return problem;
        var account = create(password, null);
        synchronized (this) {
            if (saved.accounts.putIfAbsent(key(username), account) != null) return "That username is taken.";
            save();
        }
        return null;
    }

    /** Returns null if the password is acceptable, otherwise what is wrong. */
    public static String passwordProblem(String password) {
        return password == null || password.length() < 8 || password.length() > 100
                ? "Passwords are 8 to 100 characters." : null;
    }

    /** The name of the account linked to this player, or null. */
    public synchronized String ownerOf(String uuid) {
        return saved.accounts.entrySet().stream()
                .filter(e -> uuid.equals(e.getValue().uuid()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /** The password must already have passed passwordProblem. */
    public void setPassword(String username, String password) {
        var account = create(password, null);
        synchronized (this) {
            saved.accounts.computeIfPresent(key(username),
                    (name, old) -> new Account(account.salt(), account.hash(), old.uuid()));
            save();
        }
    }

    private static Account create(String password, String uuid) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String encoded = Base64.getEncoder().encodeToString(salt);
        return new Account(encoded, hash(password, encoded), uuid);
    }

    /** Returns the account's name, or null if the name or password is wrong. */
    public String verify(String username, String password) {
        if (username == null || password == null || password.length() > 100) return null;
        Account account;
        synchronized (this) {
            account = saved.accounts.get(key(username));
        }
        // Hash even for unknown names, so the response time does not reveal which names exist.
        String salt = account == null ? "AAAAAAAAAAAAAAAAAAAAAA==" : account.salt();
        String given = hash(password, salt);
        boolean matches = account != null && MessageDigest.isEqual(
                given.getBytes(StandardCharsets.UTF_8), account.hash().getBytes(StandardCharsets.UTF_8));
        return matches ? key(username) : null;
    }

    public synchronized boolean exists(String username) {
        return saved.accounts.containsKey(key(username));
    }

    public synchronized String uuidOf(String username) {
        Account account = saved.accounts.get(key(username));
        return account == null ? null : account.uuid();
    }

    /** Claiming proves control in game, so it takes the player away from any earlier claimer. */
    public synchronized void claim(String username, String uuid) {
        saved.accounts.replaceAll((name, a) ->
                uuid.equals(a.uuid()) ? new Account(a.salt(), a.hash(), null) : a);
        saved.accounts.computeIfPresent(key(username), (name, a) -> new Account(a.salt(), a.hash(), uuid));
        save();
    }

    private void save() {
        Files2.replace(file, gson.toJson(saved).getBytes(StandardCharsets.UTF_8));
    }

    private static String key(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    private static String hash(String password, String salt) {
        try {
            var spec = new PBEKeySpec(password.toCharArray(), Base64.getDecoder().decode(salt), ITERATIONS, 256);
            var factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return Base64.getEncoder().encodeToString(factory.generateSecret(spec).getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
