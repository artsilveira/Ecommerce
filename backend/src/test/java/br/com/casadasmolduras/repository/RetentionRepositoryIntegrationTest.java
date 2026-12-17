package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.security.SessionTokens;
import java.sql.*;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.*;

class RetentionRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("retention_test");
    static final RetentionRepository retention = new RetentionRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };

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

    static String session(long user, String age) throws SQLException {
        String hash = SessionTokens.hash(SessionTokens.create());
        number(
                "INSERT INTO sessions(user_id,token_hash,created_at,expires_at) VALUES (?,?,now()-?::interval-interval '8 hours',now()-?::interval) RETURNING id",
                user,
                hash,
                age,
                age);
        return hash;
    }

    static String link(long user, String age) throws SQLException {
        String hash = SessionTokens.hash(SessionTokens.create());
        number(
                "INSERT INTO password_reset_tokens(user_id,token_hash,requested_at,expires_at) VALUES (?,?,now()-?::interval-interval '30 minutes',now()-?::interval) RETURNING id",
                user,
                hash,
                age,
                age);
        return hash;
    }

    @Test
    void deletesOnlySessionsAndLinksExpiredBeyondTheRetentionPeriod() throws Exception {
        long user = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Ana',?,'hash') RETURNING id",
                "ana-" + UUID.randomUUID() + "@exemplo.test");
        String oldSession = session(user, "31 days"),
                recentSession = session(user, "2 days"),
                oldLink = link(user, "31 days"),
                recentLink = link(user, "1 day");
        var purge = retention.purgeExpired(Duration.ofDays(30));
        assertTrue(purge.sessions() >= 1);
        assertTrue(purge.passwordResetTokens() >= 1);
        assertEquals(0, number("SELECT count(*) FROM sessions WHERE token_hash=?", oldSession));
        assertEquals(1, number("SELECT count(*) FROM sessions WHERE token_hash=?", recentSession));
        assertEquals(0, number("SELECT count(*) FROM password_reset_tokens WHERE token_hash=?", oldLink));
        assertEquals(1, number("SELECT count(*) FROM password_reset_tokens WHERE token_hash=?", recentLink));
    }

    @Test
    void listsOnlyUploadedPhotosStillUsedByProducts() throws Exception {
        String suffix = UUID.randomUUID().toString();
        long category = number("INSERT INTO categories(name,slug) VALUES ('Fotos',?) RETURNING id", "fotos-" + suffix);
        long product = number(
                "INSERT INTO products(category_id,name,slug,description,material) VALUES (?,'Moldura',?,'Teste','Madeira') RETURNING id",
                category,
                "moldura-" + suffix);
        String used = "/uploads/products/" + suffix + ".jpg";
        number(
                "INSERT INTO product_images(product_id,image_url,alt_text,display_order) VALUES (?,?,'Frente',0) RETURNING id",
                product,
                used);
        number(
                "INSERT INTO product_images(product_id,image_url,alt_text,display_order) VALUES (?,'/images/frente.webp','Lado',1) RETURNING id",
                product);
        var urls = retention.uploadedPhotosInUse("/uploads/products/");
        assertTrue(urls.contains(used));
        assertFalse(urls.contains("/images/frente.webp"));
    }

    @Test
    void rejectsNegativeRetention() {
        assertThrows(IllegalArgumentException.class, () -> retention.purgeExpired(Duration.ofDays(-1)));
    }
}
