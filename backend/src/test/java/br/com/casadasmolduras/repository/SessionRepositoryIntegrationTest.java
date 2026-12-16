package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.casadasmolduras.security.SessionTokens;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SessionRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("sessions_test");
    static final Duration ADMIN_IDLE = Duration.ofMinutes(30);
    static final Duration CUSTOMER_IDLE = Duration.ofHours(2);
    static final SessionRepository sessions = new SessionRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
    }

    static long user(String role) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "INSERT INTO users(name,email,password_hash,role) VALUES ('Sessão',?,'hash',?) RETURNING id")) {
            s.setString(1, UUID.randomUUID() + "@example.com");
            s.setString(2, role);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    static String session(long user) throws SQLException {
        String hash = SessionTokens.hash(SessionTokens.create());
        sessions.create(user, hash, Instant.now().plus(Duration.ofHours(8)), null);
        return hash;
    }

    static void idle(String hash, String interval) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "UPDATE sessions SET last_seen_at = now() - ?::interval WHERE token_hash = ?")) {
            s.setString(1, interval);
            s.setString(2, hash);
            s.executeUpdate();
        }
    }

    static Instant lastSeen(String hash) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement("SELECT last_seen_at FROM sessions WHERE token_hash = ?")) {
            s.setString(1, hash);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getTimestamp(1).toInstant();
            }
        }
    }

    static boolean active(String hash) throws SQLException {
        return sessions.findActiveUser(hash, ADMIN_IDLE, CUSTOMER_IDLE).isPresent();
    }

    @Test
    void adminSessionEndsAfterThirtyIdleMinutes() throws Exception {
        String hash = session(user("ADMIN"));
        idle(hash, "29 minutes");
        assertTrue(active(hash));
        idle(hash, "31 minutes");
        assertEquals(false, active(hash));
    }

    @Test
    void customerSessionLastsTwoIdleHours() throws Exception {
        String hash = session(user("CUSTOMER"));
        idle(hash, "1 hour 50 minutes");
        assertTrue(active(hash));
        idle(hash, "2 hours 1 minute");
        assertEquals(false, active(hash));
    }

    @Test
    void useKeepsTheSessionAliveWithoutWritingOnEveryRequest() throws Exception {
        String hash = session(user("ADMIN"));
        idle(hash, "20 minutes");
        Instant before = Instant.now();
        assertTrue(active(hash));
        Instant touched = lastSeen(hash);
        assertTrue(!touched.isBefore(before.minusSeconds(5)));
        assertTrue(active(hash));
        assertEquals(touched, lastSeen(hash));
        idle(hash, "29 minutes");
        assertTrue(active(hash));
        idle(hash, "29 minutes");
        assertTrue(active(hash));
    }

    @Test
    void revokedOrExpiredSessionsStayClosed() throws Exception {
        long user = user("CUSTOMER");
        String revoked = session(user);
        sessions.revoke(revoked);
        assertEquals(false, active(revoked));
        String expired = session(user);
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "UPDATE sessions SET created_at = now() - interval '9 hours', expires_at = now() - interval '1 hour' WHERE token_hash = ?")) {
            s.setString(1, expired);
            s.executeUpdate();
        }
        assertEquals(false, active(expired));
    }
}
