package br.com.casadasmolduras.config;

import java.net.URI;
import java.util.Objects;
import java.util.function.Function;

public record PaymentSettings(Mode mode) {
    public enum Mode {
        SIMULATED
    }

    public PaymentSettings {
        Objects.requireNonNull(mode);
    }

    public static PaymentSettings fromEnvironment(ServerSettings server, AuthSettings auth) {
        return from(System::getenv, server, auth);
    }

    static PaymentSettings from(Function<String, String> environment, ServerSettings server, AuthSettings auth) {
        String value = Objects.requireNonNullElse(environment.apply("PAYMENT_MODE"), "SIMULATED");
        Mode mode;
        try {
            mode = Mode.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("PAYMENT_MODE aceita apenas SIMULATED nesta versão.");
        }
        if (mode == Mode.SIMULATED
                && (!local(server.host()) || !local(URI.create(auth.appOrigin()).getHost())))
            throw new IllegalStateException(
                    "O pagamento simulado só funciona com APP_HOST e APP_ORIGIN locais. Integre um provedor real antes de publicar.");
        return new PaymentSettings(mode);
    }

    static boolean local(String host) {
        if (host == null) return false;
        String name = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return name.equalsIgnoreCase("localhost")
                || name.equals("::1")
                || name.matches("127\\.(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])){2}");
    }
}
