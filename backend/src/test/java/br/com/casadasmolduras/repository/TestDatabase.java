package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

final class TestDatabase {

    private static final String HOST = environment("TEST_DB_HOST", "127.0.0.1");
    private static final String PORT = environment("TEST_DB_PORT", "55443");
    private static final String OWNER = "test_owner";

    private final String name;
    private final String url;

    TestDatabase(String name) {
        this.name = name;
        this.url = "jdbc:postgresql://" + HOST + ":" + PORT + "/" + name;
    }

    void requireIsolated() throws SQLException {
        assumeTrue(
                "isolated".equals(System.getenv("TEST_DB_ALLOW_WRITES")),
                "Bancos de teste descartáveis não habilitados");
        try (var connection = owner();
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT current_user, current_database()")) {
            result.next();
            assertEquals(OWNER, result.getString(1));
            assertEquals(name, result.getString(2));
        }
    }

    String url() {
        return url;
    }

    Connection app() throws SQLException {
        return DriverManager.getConnection(url, "ecommerce_app", "");
    }

    Connection owner() throws SQLException {
        return DriverManager.getConnection(url, OWNER, "");
    }

    private static String environment(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
