package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MailSettingsTest {
    private static Map<String, String> gmail() {
        var environment = new HashMap<String, String>();
        environment.put("MAIL_TRANSPORT", "smtp");
        environment.put("SMTP_HOST", "smtp.gmail.com");
        environment.put("SMTP_USERNAME", "loja@gmail.com");
        environment.put("SMTP_PASSWORD", "abcd efgh ijkl mnop");
        environment.put("MAIL_FROM", "Casa das Molduras <loja@gmail.com>");
        return environment;
    }

    @Test
    void outboxIsTheDefault() {
        var settings = MailSettings.fromEnvironment(name -> null);
        assertEquals(MailSettings.Transport.OUTBOX, settings.transport());
        assertEquals(Path.of("outbox"), settings.outbox());
        assertEquals(MailSettings.DEFAULT_FROM, settings.from());
    }

    @Test
    void outboxAcceptsCustomFolderAndSender() {
        var settings = MailSettings.fromEnvironment(
                Map.of("MAIL_OUTBOX_DIR", "C:/emails", "MAIL_FROM", "Loja <loja@exemplo.test>")::get);
        assertEquals(Path.of("C:/emails"), settings.outbox());
        assertEquals("loja@exemplo.test", settings.sender().getAddress());
    }

    @Test
    void gmailUsesStartTlsOnPort587AndRemovesAppPasswordSpaces() {
        var settings = MailSettings.fromEnvironment(gmail()::get);
        assertEquals(MailSettings.Transport.SMTP, settings.transport());
        assertEquals(587, settings.smtpPort());
        assertEquals(MailSettings.Security.STARTTLS, settings.smtpSecurity());
        assertEquals("abcdefghijklmnop", settings.smtpPassword());
    }

    @Test
    void port465UsesImplicitTls() {
        var environment = gmail();
        environment.put("SMTP_PORT", "465");
        assertEquals(
                MailSettings.Security.SSL,
                MailSettings.fromEnvironment(environment::get).smtpSecurity());
    }

    @Test
    void smtpRequiresEveryValue() {
        for (String name : new String[] {"SMTP_HOST", "SMTP_USERNAME", "SMTP_PASSWORD", "MAIL_FROM"}) {
            var environment = gmail();
            environment.remove(name);
            var exception = assertThrows(
                    IllegalArgumentException.class, () -> MailSettings.fromEnvironment(environment::get), name);
            assertTrue(exception.getMessage().contains(name), exception.getMessage());
        }
    }

    @Test
    void rejectsUnknownOrUnsafeValues() {
        assertThrows(
                IllegalArgumentException.class,
                () -> MailSettings.fromEnvironment(Map.of("MAIL_TRANSPORT", "sendmail")::get));
        assertThrows(
                IllegalArgumentException.class,
                () -> MailSettings.fromEnvironment(Map.of("MAIL_FROM", "a@b.c\r\nBcc: x@y.z")::get));
        assertThrows(
                IllegalArgumentException.class,
                () -> MailSettings.fromEnvironment(Map.of("MAIL_FROM", "sem endereço")::get));
        for (var change : Map.of("SMTP_SECURITY", "none", "SMTP_PORT", "abc", "SMTP_HOST", "smtp.gmail.com/x")
                .entrySet()) {
            var environment = gmail();
            environment.put(change.getKey(), change.getValue());
            assertThrows(
                    IllegalArgumentException.class,
                    () -> MailSettings.fromEnvironment(environment::get),
                    change.getKey());
        }
    }

    @Test
    void gmailSenderMustMatchAccount() {
        var environment = gmail();
        environment.put("MAIL_FROM", "Casa das Molduras <outra@gmail.com>");
        assertThrows(IllegalArgumentException.class, () -> MailSettings.fromEnvironment(environment::get));
    }

    @Test
    void textNeverShowsPassword() {
        assertFalse(MailSettings.fromEnvironment(gmail()::get).toString().contains("abcdefghijklmnop"));
    }
}
