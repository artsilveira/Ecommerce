package br.com.casadasmolduras.config;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Function;

public record MailSettings(
        Transport transport,
        Path outbox,
        String from,
        String smtpHost,
        int smtpPort,
        Security smtpSecurity,
        String smtpUsername,
        String smtpPassword) {
    public static final String DEFAULT_FROM = "Casa das Molduras <nao-responda@casadasmolduras.example>";
    private static final String GMAIL = "smtp.gmail.com";

    public enum Transport {
        OUTBOX,
        SMTP
    }

    public enum Security {
        STARTTLS,
        SSL
    }

    public MailSettings {
        if (transport == null) throw new IllegalArgumentException("MAIL_TRANSPORT deve ser outbox ou smtp.");
        if (from == null || from.isBlank() || hasLineBreak(from))
            throw new IllegalArgumentException("MAIL_FROM inválido.");
        InternetAddress sender = address(from);
        if (transport == Transport.OUTBOX) {
            if (outbox == null) throw new IllegalArgumentException("MAIL_OUTBOX_DIR obrigatório.");
        } else {
            if (smtpHost == null || !smtpHost.matches("[A-Za-z0-9.-]+"))
                throw new IllegalArgumentException("SMTP_HOST obrigatório com MAIL_TRANSPORT=smtp.");
            if (smtpPort < 1 || smtpPort > 65535) throw new IllegalArgumentException("SMTP_PORT inválida.");
            if (smtpSecurity == null) throw new IllegalArgumentException("SMTP_SECURITY deve ser starttls ou ssl.");
            if (smtpUsername == null || smtpUsername.isBlank() || hasLineBreak(smtpUsername))
                throw new IllegalArgumentException("SMTP_USERNAME obrigatório com MAIL_TRANSPORT=smtp.");
            if (smtpPassword == null || smtpPassword.isEmpty())
                throw new IllegalArgumentException("SMTP_PASSWORD obrigatória com MAIL_TRANSPORT=smtp.");
            if (smtpHost.equalsIgnoreCase(GMAIL) && !sender.getAddress().equalsIgnoreCase(smtpUsername))
                throw new IllegalArgumentException("MAIL_FROM deve usar o mesmo endereço de SMTP_USERNAME no Gmail.");
        }
    }

    public static MailSettings fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    static MailSettings fromEnvironment(Function<String, String> environment) {
        Transport transport =
                switch (value(environment, "MAIL_TRANSPORT", "outbox").toLowerCase(Locale.ROOT)) {
                    case "outbox" -> Transport.OUTBOX;
                    case "smtp" -> Transport.SMTP;
                    default -> null;
                };
        if (transport != Transport.SMTP) {
            return new MailSettings(
                    transport,
                    Path.of(value(environment, "MAIL_OUTBOX_DIR", "outbox")),
                    value(environment, "MAIL_FROM", DEFAULT_FROM),
                    null,
                    0,
                    null,
                    null,
                    null);
        }
        int port = port(value(environment, "SMTP_PORT", "587"));
        Security security = switch (value(environment, "SMTP_SECURITY", port == 465 ? "ssl" : "starttls")
                .toLowerCase(Locale.ROOT)) {
            case "starttls" -> Security.STARTTLS;
            case "ssl" -> Security.SSL;
            default -> null;
        };
        String host = value(environment, "SMTP_HOST", null);
        String password = environment.apply("SMTP_PASSWORD");
        if (password != null && host != null && host.equalsIgnoreCase(GMAIL)) password = password.replaceAll("\\s", "");
        return new MailSettings(
                transport,
                null,
                value(environment, "MAIL_FROM", null),
                host,
                port,
                security,
                value(environment, "SMTP_USERNAME", null),
                password);
    }

    public InternetAddress sender() {
        return address(from);
    }

    @Override
    public String toString() {
        return "MailSettings[transport=" + transport + ", outbox=" + outbox + ", from=" + from + ", smtpHost="
                + smtpHost + ", smtpPort=" + smtpPort + ", smtpSecurity=" + smtpSecurity + ", smtpUsername="
                + smtpUsername + ", smtpPassword=***]";
    }

    private static InternetAddress address(String value) {
        try {
            InternetAddress address = new InternetAddress(value, true);
            if (!address.getAddress().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) throw new AddressException();
            return address;
        } catch (AddressException exception) {
            throw new IllegalArgumentException("MAIL_FROM inválido.");
        }
    }

    private static int port(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("SMTP_PORT inválida.");
        }
    }

    private static boolean hasLineBreak(String value) {
        return value.chars().anyMatch(c -> c == '\r' || c == '\n');
    }

    private static String value(Function<String, String> environment, String name, String fallback) {
        String value = environment.apply(name);
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
