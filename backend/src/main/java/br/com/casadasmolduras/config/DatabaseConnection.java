package br.com.casadasmolduras.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.function.Function;

public final class DatabaseConnection {

    static final int DEFAULT_POOL_SIZE = 10;

    private static HikariDataSource pool;

    private DatabaseConnection() {}

    public static Connection open() throws SQLException {
        return pool().getConnection();
    }

    public static boolean isAvailable() {
        try (Connection connection = open()) {
            return connection.isValid(2);
        } catch (SQLException | IllegalStateException exception) {
            return false;
        }
    }

    public static synchronized void close() {
        if (pool != null) {
            pool.close();
            pool = null;
        }
    }

    private static synchronized HikariDataSource pool() {
        if (pool == null) pool = new HikariDataSource(config(System::getenv));
        return pool;
    }

    static HikariConfig config(Function<String, String> environment) {
        var config = new HikariConfig();
        config.setPoolName("casa-das-molduras");
        config.setJdbcUrl(required(environment, "DB_URL"));
        config.setUsername(required(environment, "DB_USER"));
        config.setPassword(required(environment, "DB_PASSWORD"));
        config.setMaximumPoolSize(poolSize(environment.apply("DB_POOL_SIZE")));
        config.setConnectionTimeout(10_000);
        config.setInitializationFailTimeout(-1);
        return config;
    }

    private static int poolSize(String value) {
        if (value == null || value.isBlank()) return DEFAULT_POOL_SIZE;
        try {
            int size = Integer.parseInt(value.trim());
            if (size >= 1 && size <= 50) return size;
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalStateException("DB_POOL_SIZE deve estar entre 1 e 50.");
    }

    private static String required(Function<String, String> environment, String name) {
        String value = environment.apply(name);

        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Variável de ambiente obrigatória não configurada: " + name);
        }

        return value;
    }
}
