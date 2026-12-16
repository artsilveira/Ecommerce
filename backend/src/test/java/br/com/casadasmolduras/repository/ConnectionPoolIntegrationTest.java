package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ConnectionPoolIntegrationTest {
    static final TestDatabase db = new TestDatabase("retention_test");

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
    }

    @Test
    void returnedConnectionIsResetBeforeBeingReused() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl(db.url());
        config.setUsername("ecommerce_app");
        config.setPassword("");
        config.setMaximumPoolSize(1);
        try (var pool = new HikariDataSource(config)) {
            try (Connection connection = pool.getConnection()) {
                connection.setAutoCommit(false);
                connection.setReadOnly(true);
                connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                try (var statement = connection.createStatement()) {
                    statement.execute("SELECT pg_advisory_xact_lock(42)");
                }
            }
            try (Connection connection = pool.getConnection();
                    var statement = connection.createStatement();
                    var result = statement.executeQuery(
                            "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND pid = pg_backend_pid()")) {
                assertTrue(connection.getAutoCommit());
                assertFalse(connection.isReadOnly());
                assertEquals(Connection.TRANSACTION_READ_COMMITTED, connection.getTransactionIsolation());
                result.next();
                assertEquals(0, result.getInt(1));
            }
        }
    }
}
