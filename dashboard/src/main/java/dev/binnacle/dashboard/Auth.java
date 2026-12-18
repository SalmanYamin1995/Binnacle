package dev.binnacle.dashboard;

import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.Tokens;
import java.util.HashMap;
import java.util.Map;

/** Sessions, pending claim links and attempt limits, kept in memory. Only token hashes are stored. */
public final class Auth {
    public static final long CLAIM_MILLIS = 10 * 60_000;
    public static final long SESSION_MILLIS = 7 * 24 * 60 * 60_000L;
    public static final long WINDOW_MILLIS = 5 * 60_000;
    public static final int MAX_ATTEMPTS = 20;

    private record Claim(ClaimLink link, long expires) {}
    private record Session(String username, long expires) {}
    private record Attempts(int count, long since) {}

    private final Map<String, Claim> claims = new HashMap<>();
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<String, Attempts> attempts = new HashMap<>();

    public synchronized void addClaim(ClaimLink link, long now) {
        claims.values().removeIf(c -> c.expires() < now);
        // A player's newest link replaces their older ones.
        claims.values().removeIf(c -> c.link().uuid().equals(link.uuid()));
        claims.put(link.tokenHash(), new Claim(link, now + CLAIM_MILLIS));
    }

    public synchronized ClaimLink peek(String token, long now) {
        if (token == null) return null;
        Claim claim = claims.get(Tokens.hash(token));
        return claim == null || claim.expires() < now ? null : claim.link();
    }

    public synchronized ClaimLink take(String token, long now) {
        ClaimLink link = peek(token, now);
        if (link != null) claims.remove(link.tokenHash());
        return link;
    }

    public synchronized String open(String username, long now) {
        sessions.values().removeIf(s -> s.expires() < now);
        String session = Tokens.random();
        sessions.put(Tokens.hash(session), new Session(username, now + SESSION_MILLIS));
        return session;
    }

    public synchronized String user(String session, long now) {
        if (session == null) return null;
        Session found = sessions.get(Tokens.hash(session));
        return found == null || found.expires() < now ? null : found.username();
    }

    public synchronized void end(String session) {
        if (session != null) sessions.remove(Tokens.hash(session));
    }

    public synchronized void endAll(String username) {
        sessions.values().removeIf(s -> s.username().equals(username));
    }

    /** False once a key has used up its attempts for this window. */
    public synchronized boolean attempt(String key, long now) {
        attempts.values().removeIf(a -> now - a.since() > WINDOW_MILLIS);
        Attempts a = attempts.merge(key, new Attempts(1, now), (old, one) -> new Attempts(old.count() + 1, old.since()));
        return a.count() <= MAX_ATTEMPTS;
    }
}
