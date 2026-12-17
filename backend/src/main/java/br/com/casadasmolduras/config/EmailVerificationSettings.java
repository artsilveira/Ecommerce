package br.com.casadasmolduras.config;

import java.time.Duration;
import java.util.function.Function;

public record EmailVerificationSettings(String confirmationUrl, Duration validity, int hourlyLimit) {
    public static final Duration VALIDITY = Duration.ofHours(48);
    public static final int HOURLY_LIMIT = 3;

    public EmailVerificationSettings {
        if (confirmationUrl == null || !confirmationUrl.matches("https?://[^\\s\"'<>\\\\]+"))
            throw new IllegalArgumentException("EMAIL_CONFIRMATION_URL deve ser um endereço HTTP ou HTTPS.");
        if (validity == null || validity.isNegative() || validity.isZero())
            throw new IllegalArgumentException("Validade inválida.");
        if (hourlyLimit < 1) throw new IllegalArgumentException("Limite inválido.");
    }

    public static EmailVerificationSettings fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    static EmailVerificationSettings fromEnvironment(Function<String, String> environment) {
        String value = environment.apply("EMAIL_CONFIRMATION_URL");
        return new EmailVerificationSettings(
                value == null || value.isBlank() ? "http://127.0.0.1:5173/#confirm-email/" : value.strip(),
                VALIDITY,
                HOURLY_LIMIT);
    }

    public String link(String token) {
        return confirmationUrl + token;
    }
}
