package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class StoreNotificationSettingsTest {
    static final MailSettings MAIL =
            MailSettings.fromEnvironment(Map.of("MAIL_FROM", "Casa das Molduras <loja@exemplo.test>")::get);

    @Test
    void defaultsToTheSenderAddressWithoutLink() {
        var settings = StoreNotificationSettings.fromEnvironment(Map.<String, String>of()::get, MAIL);
        assertEquals("loja@exemplo.test", settings.recipient());
        assertNull(settings.link("#admin/order/1"));
    }

    @Test
    void usesTheConfiguredAddressAndSite() {
        var settings = StoreNotificationSettings.fromEnvironment(
                Map.of("STORE_NOTIFICATION_EMAIL", " tia@exemplo.test ", "SITE_URL", "http://127.0.0.1:5173/")::get,
                MAIL);
        assertEquals("tia@exemplo.test", settings.recipient());
        assertEquals("http://127.0.0.1:5173/#admin/order/1", settings.link("#admin/order/1"));
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new StoreNotificationSettings("sem-arroba", null));
        assertThrows(
                IllegalArgumentException.class, () -> new StoreNotificationSettings("a@b.com\nBcc: x@y.com", null));
        assertThrows(IllegalArgumentException.class, () -> new StoreNotificationSettings("Tia <a@b.com>", null));
        assertThrows(IllegalArgumentException.class, () -> new StoreNotificationSettings("a@b.com", "ftp://x"));
    }
}
