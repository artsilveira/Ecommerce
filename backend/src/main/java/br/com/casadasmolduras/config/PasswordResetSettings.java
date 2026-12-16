package br.com.casadasmolduras.config;

import java.time.Duration;
import java.util.function.Function;

public record PasswordResetSettings(String resetUrl, Duration validity, int hourlyLimit) {
    public static final Duration VALIDITY = Duration.ofMinutes(30);
    public static final int HOURLY_LIMIT = 3;

    public PasswordResetSettings {
        if (resetUrl == null || !resetUrl.matches("https?://[^\\s\"'<>\\\\]+"))
            throw new IllegalArgumentException("PASSWORD_RESET_URL deve ser um endereço HTTP ou HTTPS.");
        if (validity == null || validity.isNegative() || validity.isZero())
            throw new IllegalArgumentException("Validade inválida.");
        if (hourlyLimit < 1) throw new IllegalArgumentException("Limite inválido.");
    }

    public static PasswordResetSettings fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    static PasswordResetSettings fromEnvironment(Function<String, String> environment) {
        String value = environment.apply("PASSWORD_RESET_URL");
        return new PasswordResetSettings(
                value == null || value.isBlank() ? "http://127.0.0.1:5173/#reset-password/" : value.strip(),
                VALIDITY,
                HOURLY_LIMIT);
    }

    public String link(String token) {
        return resetUrl + token;
    }
}
