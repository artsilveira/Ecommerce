package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.repository.EmailVerificationRepository.Request;
import br.com.casadasmolduras.security.SessionTokens;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class EmailVerificationRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("email_verification_test");
    static final Duration VALIDITY = Duration.ofHours(48);
    static final EmailVerificationRepository tokens = new EmailVerificationRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
    }

    static long number(String sql, Object... args) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    static void sql(String sql, Object... args) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            s.execute();
        }
    }

    static long user() throws SQLException {
        return number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Bia',?,'hash') RETURNING id",
                "bia-" + UUID.randomUUID() + "@exemplo.test");
    }

    static String token(long user) throws SQLException {
        String hash = SessionTokens.hash(SessionTokens.create());
        assertEquals(Request.CREATED, tokens.create(user, hash, VALIDITY, 3));
        return hash;
    }

    static boolean verified(long user) throws SQLException {
        return number("SELECT count(*) FROM users WHERE id=? AND email_verified_at IS NOT NULL", user) == 1;
    }

    @Test
    void newAccountStartsUnverifiedAndLinkConfirmsItOnce() throws Exception {
        long user = user();
        assertFalse(verified(user));
        String first = token(user), second = token(user);
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM email_verification_tokens WHERE token_hash=? AND invalidated_at IS NOT NULL",
                        first));
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM email_verification_tokens WHERE token_hash=? AND expires_at BETWEEN now()+interval '47 hours' AND now()+interval '49 hours'",
                        second));
        assertFalse(tokens.confirm(first));
        assertTrue(tokens.confirm(second));
        assertTrue(verified(user));
        assertFalse(tokens.confirm(second));
        assertEquals(
                Request.ALREADY_VERIFIED, tokens.create(user, SessionTokens.hash(SessionTokens.create()), VALIDITY, 3));
    }

    @Test
    void hourlyLimitInactiveAccountAndExpiredLinks() throws Exception {
        long user = user();
        token(user);
        token(user);
        String last = token(user);
        assertEquals(
                Request.LIMIT_REACHED, tokens.create(user, SessionTokens.hash(SessionTokens.create()), VALIDITY, 3));
        sql(
                "UPDATE email_verification_tokens SET requested_at=now()-interval '3 days', expires_at=now()-interval '1 day' WHERE token_hash=?",
                last);
        assertFalse(tokens.confirm(last));
        assertFalse(verified(user));

        long inactive = user();
        String hash = token(inactive);
        sql("UPDATE users SET is_active=false WHERE id=?", inactive);
        assertFalse(tokens.confirm(hash));
        assertFalse(verified(inactive));
        assertEquals(
                Request.INACTIVE, tokens.create(inactive, SessionTokens.hash(SessionTokens.create()), VALIDITY, 3));
        assertEquals(Request.INACTIVE, tokens.create(-1, SessionTokens.hash(SessionTokens.create()), VALIDITY, 3));
    }

    @Test
    void concurrentConfirmationsUseTheLinkOnlyOnce() throws Exception {
        long user = user();
        String hash = token(user);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                results.add(pool.submit(() -> {
                    start.await();
                    return tokens.confirm(hash);
                }));
            start.countDown();
            int confirmed = 0;
            for (var result : results) if (result.get()) confirmed++;
            assertEquals(1, confirmed);
        }
        assertTrue(verified(user));
    }

    @Test
    void appRoleOnlyChangesTheEndOfALink() throws Exception {
        long user = user();
        token(user);
        try (var c = db.app();
                var s = c.createStatement()) {
            assertThrows(
                    SQLException.class,
                    () -> s.executeUpdate("UPDATE email_verification_tokens SET token_hash = token_hash"));
        }
        try (var c = db.app();
                var s = c.createStatement()) {
            assertThrows(
                    SQLException.class,
                    () -> s.executeUpdate("UPDATE email_verification_tokens SET expires_at = expires_at"));
        }
    }
}
