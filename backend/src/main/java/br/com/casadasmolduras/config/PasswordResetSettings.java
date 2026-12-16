package br.com.casadasmolduras.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Function;

public record PasswordResetSettings(String resetUrl, Path outbox, String from, Duration validity, int hourlyLimit) {
    public static final Duration VALIDITY = Duration.ofMinutes(30);
    public static final int HOURLY_LIMIT = 3;

    public PasswordResetSettings {
        if (resetUrl == null || !resetUrl.matches("https?://[^\\s\"'<>\\\\]+")) throw new IllegalArgumentException("PASSWORD_RESET_URL deve ser um endereço HTTP ou HTTPS.");
        if (outbox == null) throw new IllegalArgumentException("MAIL_OUTBOX_DIR obrigatório.");
        if (from == null || from.isBlank() || from.chars().anyMatch(c -> c == '\r' || c == '\n')) throw new IllegalArgumentException("MAIL_FROM inválido.");
        if (validity == null || validity.isNegative() || validity.isZero()) throw new IllegalArgumentException("Validade inválida.");
        if (hourlyLimit < 1) throw new IllegalArgumentException("Limite inválido.");
    }

    public static PasswordResetSettings fromEnvironment() { return fromEnvironment(System::getenv); }

    static PasswordResetSettings fromEnvironment(Function<String, String> environment) {
        return new PasswordResetSettings(
            value(environment, "PASSWORD_RESET_URL", "http://127.0.0.1:5173/#reset-password/"),
            Path.of(value(environment, "MAIL_OUTBOX_DIR", "outbox")),
            value(environment, "MAIL_FROM", "Casa das Molduras <nao-responda@casadasmolduras.example>"),
            VALIDITY, HOURLY_LIMIT);
    }

    public String link(String token) { return resetUrl + token; }

    private static String value(Function<String, String> environment, String name, String fallback) {
        String value = environment.apply(name);
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
