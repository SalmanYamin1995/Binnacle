package dev.binnacle.dashboard;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccountsTest {
    @TempDir Path dir;

    Accounts accounts() { return new Accounts(dir.resolve("accounts.json")); }

    @Test void registersVerifiesAndSurvivesRestart() throws Exception {
        assertNull(accounts().register("Steve", "correct horse"));
        assertEquals("steve", accounts().verify("STEVE", "correct horse"));
        assertNull(accounts().verify("steve", "wrong password"));
        assertNull(accounts().verify("nobody", "correct horse"));
        assertFalse(Files.readString(dir.resolve("accounts.json")).contains("correct horse"));
    }

    @Test void rejectsBadNamesShortPasswordsAndDuplicates() {
        var a = accounts();
        assertNotNull(a.register("x", "long enough pw"));
        assertNotNull(a.register("bad name", "long enough pw"));
        assertNotNull(a.register("good", "short"));
        assertNull(a.register("good", "long enough pw"));
        assertNotNull(a.register("GOOD", "long enough pw"));
    }

    @Test void aMinecraftAccountBelongsToTheLatestClaimer() {
        var a = accounts();
        a.register("first", "password one");
        a.register("second", "password two");
        a.claim("first", "uuid-1");
        a.claim("second", "uuid-1");
        assertNull(a.uuidOf("first"));
        assertEquals("uuid-1", a.uuidOf("second"));
    }
}
