package br.com.casadasmolduras.config;

import java.net.URI;
import java.util.Objects;
import java.util.function.Function;

public record PaymentSettings(Mode mode, MercadoPagoSettings mercadoPago) {
    public enum Mode {
        SIMULATED,
        MERCADO_PAGO
    }

    public PaymentSettings {
        Objects.requireNonNull(mode);
        if ((mode == Mode.MERCADO_PAGO) != (mercadoPago != null))
            throw new IllegalArgumentException("Configuração do Mercado Pago inconsistente.");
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
            throw new IllegalArgumentException("PAYMENT_MODE aceita SIMULATED ou MERCADO_PAGO.");
        }
        if (mode == Mode.MERCADO_PAGO)
            return new PaymentSettings(
                    mode,
                    new MercadoPagoSettings(
                            environment.apply("MERCADOPAGO_ACCESS_TOKEN"),
                            environment.apply("MERCADOPAGO_WEBHOOK_SECRET"),
                            Objects.requireNonNullElse(environment.apply("SITE_URL"), auth.appOrigin()),
                            Objects.requireNonNullElse(
                                    environment.apply("MERCADOPAGO_API_URL"), "https://api.mercadopago.com")));
        if (!local(server.host()) || !local(URI.create(auth.appOrigin()).getHost()))
            throw new IllegalStateException(
                    "O pagamento simulado só funciona com APP_HOST e APP_ORIGIN locais. Use PAYMENT_MODE=MERCADO_PAGO antes de publicar.");
        return new PaymentSettings(mode, null);
    }

    static boolean local(String host) {
        if (host == null) return false;
        String name = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return name.equalsIgnoreCase("localhost")
                || name.equals("::1")
                || name.matches("127\\.(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])){2}");
    }
}
