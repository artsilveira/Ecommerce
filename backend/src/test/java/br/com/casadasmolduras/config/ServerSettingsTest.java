package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ServerSettingsTest {

    @Test
    void acceptsHostAndPort() {
        var settings = new ServerSettings("0.0.0.0", 9090);
        assertEquals("0.0.0.0", settings.host());
        assertEquals(9090, settings.port());
    }

    @Test
    void rejectsBlankHostAndPortOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> new ServerSettings(" ", 8080));
        assertThrows(IllegalArgumentException.class, () -> new ServerSettings("127.0.0.1", 0));
        assertThrows(IllegalArgumentException.class, () -> new ServerSettings("127.0.0.1", 65536));
    }
}
