package dev.binnacle.dashboard;

import static org.junit.jupiter.api.Assertions.*;

import dev.binnacle.protocol.ClaimLink;
import dev.binnacle.protocol.Tokens;
import org.junit.jupiter.api.Test;

class AuthTest {
    @Test void claimCanBePeekedButTakenOnce() {
        var auth = new Auth();
        auth.addClaim(new ClaimLink(Tokens.hash("t"), "u", "Steve"), 0);
        assertEquals("Steve", auth.peek("t", 1).name());
        assertEquals("u", auth.take("t", 2).uuid());
        assertNull(auth.take("t", 3));
    }

    @Test void claimsAndSessionsExpire() {
        var auth = new Auth();
        auth.addClaim(new ClaimLink(Tokens.hash("t"), "u", "Steve"), 0);
        assertNull(auth.take("t", Auth.CLAIM_MILLIS + 1));
        String session = auth.open("steve", 0);
        assertEquals("steve", auth.user(session, 1));
        assertNull(auth.user(session, Auth.SESSION_MILLIS + 1));
        assertNull(auth.user(null, 0));
    }

    @Test void repeatedAttemptsAreThrottled() {
        var auth = new Auth();
        for (int i = 0; i < Auth.MAX_ATTEMPTS; i++) assertTrue(auth.attempt("ip", 0));
        assertFalse(auth.attempt("ip", 1));
        assertTrue(auth.attempt("ip", Auth.WINDOW_MILLIS + 1));
    }
}
