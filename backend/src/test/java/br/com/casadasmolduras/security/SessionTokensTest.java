package br.com.casadasmolduras.security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SessionTokensTest {
    @Test
    void separatesSessionTokenStoredHashAndCsrfToken() {
        String token = SessionTokens.create();
        String other = SessionTokens.create();
        assertTrue(SessionTokens.isValid(token));
        assertNotEquals(token, other);
        assertEquals(64, SessionTokens.hash(token).length());
        assertNotEquals(token, SessionTokens.hash(token));
        assertNotEquals(SessionTokens.hash(token), SessionTokens.hash(other));
        String csrf = SessionTokens.csrfToken(token);
        assertNotEquals(token, csrf);
        assertTrue(SessionTokens.validCsrf(token, csrf));
        assertFalse(SessionTokens.validCsrf(other, csrf));
        assertFalse(SessionTokens.validCsrf(token, null));
        assertFalse(SessionTokens.validCsrf(null, csrf));
        assertFalse(SessionTokens.isValid("short"));
        assertThrows(IllegalArgumentException.class, () -> SessionTokens.hash("short"));
    }
}
