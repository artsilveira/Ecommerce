package br.com.casadasmolduras.security;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TotpTest {
    static final String RFC_SECRET = Totp.encode("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void matchesTheRfc6238Vectors() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", RFC_SECRET);
        assertEquals("287082", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(59))));
        assertEquals("081804", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1111111109))));
        assertEquals("005924", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1234567890))));
        assertEquals("279037", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(2000000000))));
    }

    @Test
    void acceptsOneStepOfClockDifferenceAndNothingMore() {
        Instant now = Instant.ofEpochSecond(1234567890);
        long step = Totp.step(now);
        assertEquals(
                step,
                Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step), now).getAsLong());
        assertEquals(
                step - 1,
                Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now)
                        .getAsLong());
        assertEquals(
                step + 1,
                Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now)
                        .getAsLong());
        assertTrue(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step - 2), now)
                .isEmpty());
        assertTrue(Totp.matchingStep(RFC_SECRET, "12345", now).isEmpty());
        assertTrue(Totp.matchingStep(RFC_SECRET, "abcdef", now).isEmpty());
        assertTrue(Totp.matchingStep("curto", "123456", now).isEmpty());
    }

    @Test
    void newSecretsAreRandomBase32() {
        String secret = Totp.newSecret();
        assertTrue(Totp.validSecret(secret), secret);
        assertNotEquals(secret, Totp.newSecret());
        assertArrayEquals(Totp.decode(secret), Totp.decode(Totp.encode(Totp.decode(secret))));
    }

    @Test
    void uriNamesTheStoreAndTheAccount() {
        assertEquals(
                "otpauth://totp/Casa%20das%20Molduras%3Aloja%40exemplo.test?secret=" + RFC_SECRET
                        + "&issuer=Casa%20das%20Molduras&algorithm=SHA1&digits=6&period=30",
                Totp.uri(RFC_SECRET, "loja@exemplo.test"));
    }
}
