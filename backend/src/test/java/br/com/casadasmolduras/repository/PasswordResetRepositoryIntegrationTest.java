package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.security.SessionTokens;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class PasswordResetRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("password_reset_test");
    static final Duration VALIDITY = Duration.ofMinutes(30);
    static final PasswordResetRepository tokens = new PasswordResetRepository() {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };

    static Connection app() throws SQLException {
        return db.app();
    }

    static Connection owner() throws SQLException {
        return db.owner();
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
    }

    static long number(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    static String text(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getString(1);
            }
        }
    }

    static void sql(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            s.execute();
        }
    }

    static long user() throws SQLException {
        return number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Ana',?,'hash-antigo') RETURNING id",
                "ana-" + UUID.randomUUID() + "@exemplo.test");
    }

    static void session(long user) throws SQLException {
        sql(
                "INSERT INTO sessions(user_id,token_hash,expires_at) VALUES (?,?,now()+interval '8 hours')",
                user,
                SessionTokens.hash(SessionTokens.create()));
    }

    static String token(long user) throws SQLException {
        String hash = SessionTokens.hash(SessionTokens.create());
        assertTrue(tokens.create(user, hash, VALIDITY, 3));
        return hash;
    }

    static long state(String hash, String column) throws SQLException {
        return number(
                "SELECT count(*) FROM password_reset_tokens WHERE token_hash=? AND " + column + " IS NOT NULL", hash);
    }

    @Test
    void requestStoresHashWithDeadlineAndInvalidatesPreviousLinks() throws Exception {
        long user = user();
        String first = token(user), second = token(user);
        assertEquals(1, state(first, "invalidated_at"));
        assertEquals(0, state(second, "invalidated_at"));
        long minutes = number(
                "SELECT round(extract(epoch FROM expires_at-requested_at)/60) FROM password_reset_tokens WHERE token_hash=?",
                second);
        assertEquals(30, minutes);
        assertFalse(tokens.resetPassword(first, "hash-novo"));
        assertEquals("hash-antigo", text("SELECT password_hash FROM users WHERE id=?", user));
    }

    @Test
    void hourlyLimitAndInactiveAccountsCreateNothing() throws Exception {
        long user = user();
        for (int i = 0; i < 3; i++) token(user);
        assertFalse(tokens.create(user, SessionTokens.hash(SessionTokens.create()), VALIDITY, 3));
        assertEquals(3, number("SELECT count(*) FROM password_reset_tokens WHERE user_id=?", user));
        long inactive = user();
        sql("UPDATE users SET is_active=false WHERE id=?", inactive);
        assertFalse(tokens.create(inactive, SessionTokens.hash(SessionTokens.create()), VALIDITY, 3));
        assertEquals(0, number("SELECT count(*) FROM password_reset_tokens WHERE user_id=?", inactive));
    }

    @Test
    void resetChangesPasswordOnceAndRevokesEverySession() throws Exception {
        long user = user(), other = user();
        session(user);
        session(user);
        session(other);
        String hash = token(user);
        assertTrue(tokens.resetPassword(hash, "hash-novo"));
        assertEquals("hash-novo", text("SELECT password_hash FROM users WHERE id=?", user));
        assertEquals(1, state(hash, "used_at"));
        assertEquals(0, number("SELECT count(*) FROM sessions WHERE user_id=? AND revoked_at IS NULL", user));
        assertEquals(1, number("SELECT count(*) FROM sessions WHERE user_id=? AND revoked_at IS NULL", other));
        assertFalse(tokens.resetPassword(hash, "hash-outro"));
        assertEquals("hash-novo", text("SELECT password_hash FROM users WHERE id=?", user));
    }

    @Test
    void expiredTokensAndInactiveAccountsAreRefused() throws Exception {
        long user = user();
        String hash = token(user);
        sql(
                "UPDATE password_reset_tokens SET requested_at=now()-interval '2 hours',expires_at=now()-interval '1 hour' WHERE token_hash=?",
                hash);
        assertFalse(tokens.resetPassword(hash, "hash-novo"));
        long inactive = user();
        String pending = token(inactive);
        sql("UPDATE users SET is_active=false WHERE id=?", inactive);
        assertFalse(tokens.resetPassword(pending, "hash-novo"));
        assertEquals(0, state(pending, "used_at"));
        assertEquals("hash-antigo", text("SELECT password_hash FROM users WHERE id=?", inactive));
    }

    @Test
    void concurrentConfirmationsUseTheTokenOnce() throws Exception {
        long user = user();
        String hash = token(user);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String password = "hash-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    return tokens.resetPassword(hash, password);
                }));
            }
            start.countDown();
            int changed = 0;
            for (var result : results) if (result.get(20, TimeUnit.SECONDS)) changed++;
            assertEquals(1, changed);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, state(hash, "used_at"));
    }

    @Test
    void runtimeRoleCannotRewriteTokens() throws Exception {
        long user = user();
        String hash = token(user);
        try (var c = app();
                var s = c.createStatement()) {
            assertThrows(
                    SQLException.class,
                    () -> s.execute("UPDATE password_reset_tokens SET expires_at=now()+interval '1 day'"));
            assertThrows(SQLException.class, () -> s.execute("UPDATE users SET role='ADMIN'"));
        }
        assertEquals(1, number("SELECT count(*) FROM password_reset_tokens WHERE token_hash=?", hash));
    }
}
