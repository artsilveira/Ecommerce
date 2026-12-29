package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.security.Totp;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class TwoFactorRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("sessions_test");
    static final TwoFactorRepository factors = new TwoFactorRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
    }

    static long admin() throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "INSERT INTO users(name,email,password_hash,role) VALUES ('Loja',?,'hash','ADMIN') RETURNING id")) {
            s.setString(1, UUID.randomUUID() + "@example.com");
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    @Test
    void prepareEnableUseAndDisable() throws Exception {
        long id = admin();
        assertFalse(factors.status(id).orElseThrow().enabled());
        String secret = Totp.newSecret();
        assertTrue(factors.prepare(id, secret));
        assertFalse(factors.useStep(id, 10));
        assertFalse(factors.enable(id, Totp.newSecret(), 10));
        assertTrue(factors.enable(id, secret, 10));
        assertFalse(factors.prepare(id, Totp.newSecret()));
        assertEquals(secret, factors.status(id).orElseThrow().secret());
        assertFalse(factors.useStep(id, 10));
        assertTrue(factors.useStep(id, 11));
        assertFalse(factors.useStep(id, 11));
        assertTrue(factors.disable(id));
        var status = factors.status(id).orElseThrow();
        assertFalse(status.enabled());
        assertNull(status.secret());
        assertFalse(factors.disable(id));
    }

    @Test
    void invalidSecretIsRefusedByTheDatabase() throws Exception {
        long id = admin();
        assertThrows(SQLException.class, () -> factors.prepare(id, "abc"));
    }
}
