package br.com.casadasmolduras.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PasswordResetSettingsTest {
    @Test
    void defaultsPointToLocalFrontendAndOutbox() {
        var settings = PasswordResetSettings.fromEnvironment(name -> null);
        assertEquals("http://127.0.0.1:5173/#reset-password/abc", settings.link("abc"));
        assertEquals(Path.of("outbox"), settings.outbox());
        assertEquals(Duration.ofMinutes(30), settings.validity());
        assertEquals(3, settings.hourlyLimit());
    }

    @Test
    void environmentOverridesDefaults() {
        var environment = Map.of("PASSWORD_RESET_URL", "https://loja.example/#reset-password/", "MAIL_OUTBOX_DIR", "C:/emails", "MAIL_FROM", "Loja <loja@exemplo.test>");
        var settings = PasswordResetSettings.fromEnvironment(environment::get);
        assertEquals("https://loja.example/#reset-password/x", settings.link("x"));
        assertEquals(Path.of("C:/emails"), settings.outbox());
        assertEquals("Loja <loja@exemplo.test>", settings.from());
    }

    @Test
    void rejectsUnsafeValues() {
        assertThrows(IllegalArgumentException.class, () -> PasswordResetSettings.fromEnvironment(Map.of("PASSWORD_RESET_URL", "javascript:alert(1)")::get));
        assertThrows(IllegalArgumentException.class, () -> PasswordResetSettings.fromEnvironment(Map.of("MAIL_FROM", "a@b.c\r\nBcc: x@y.z")::get));
    }
}
