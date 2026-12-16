package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatabaseConnectionTest {
    private static Map<String, String> environment() {
        var environment = new HashMap<String, String>();
        environment.put("DB_URL", "jdbc:postgresql://127.0.0.1:5432/casa_das_molduras");
        environment.put("DB_USER", "ecommerce_app");
        environment.put("DB_PASSWORD", "segredo");
        return environment;
    }

    @Test
    void poolUsesTheConnectionVariablesAndTenConnectionsByDefault() {
        var config = DatabaseConnection.config(environment()::get);
        assertEquals("jdbc:postgresql://127.0.0.1:5432/casa_das_molduras", config.getJdbcUrl());
        assertEquals("ecommerce_app", config.getUsername());
        assertEquals(DatabaseConnection.DEFAULT_POOL_SIZE, config.getMaximumPoolSize());
        assertEquals(-1, config.getInitializationFailTimeout());
    }

    @Test
    void poolSizeCanBeChangedWithinLimits() {
        var environment = environment();
        environment.put("DB_POOL_SIZE", "4");
        assertEquals(4, DatabaseConnection.config(environment::get).getMaximumPoolSize());
        for (String invalid : new String[] {"0", "51", "dez"}) {
            environment.put("DB_POOL_SIZE", invalid);
            assertThrows(IllegalStateException.class, () -> DatabaseConnection.config(environment::get));
        }
    }

    @Test
    void missingVariableIsReported() {
        var environment = environment();
        environment.remove("DB_PASSWORD");
        var error = assertThrows(IllegalStateException.class, () -> DatabaseConnection.config(environment::get));
        assertTrue(error.getMessage().contains("DB_PASSWORD"));
    }
}
