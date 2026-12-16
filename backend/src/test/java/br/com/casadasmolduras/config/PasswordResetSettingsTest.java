package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PasswordResetSettingsTest {
    @Test
    void defaultsPointToLocalFrontend() {
        var settings = PasswordResetSettings.fromEnvironment(name -> null);
        assertEquals("http://127.0.0.1:5173/#reset-password/abc", settings.link("abc"));
        assertEquals(Duration.ofMinutes(30), settings.validity());
        assertEquals(3, settings.hourlyLimit());
    }

    @Test
    void environmentOverridesLink() {
        var settings = PasswordResetSettings.fromEnvironment(
                Map.of("PASSWORD_RESET_URL", "https://loja.example/#reset-password/")::get);
        assertEquals("https://loja.example/#reset-password/x", settings.link("x"));
    }

    @Test
    void rejectsUnsafeLink() {
        assertThrows(
                IllegalArgumentException.class,
                () -> PasswordResetSettings.fromEnvironment(Map.of("PASSWORD_RESET_URL", "javascript:alert(1)")::get));
    }
}
