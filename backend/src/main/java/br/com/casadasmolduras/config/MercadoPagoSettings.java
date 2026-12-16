package br.com.casadasmolduras.config;

import java.net.URI;
import java.util.Objects;

public record MercadoPagoSettings(String accessToken, String webhookSecret, String siteUrl, String apiUrl) {
    public MercadoPagoSettings {
        if (accessToken == null || accessToken.isBlank() || !accessToken.equals(accessToken.strip()))
            throw new IllegalArgumentException("MERCADOPAGO_ACCESS_TOKEN obrigatório com PAYMENT_MODE=MERCADO_PAGO.");
        if (webhookSecret != null && webhookSecret.isBlank()) webhookSecret = null;
        siteUrl = origin(siteUrl, "SITE_URL");
        apiUrl = origin(apiUrl, "MERCADOPAGO_API_URL");
        if (!PaymentSettings.local(URI.create(siteUrl).getHost())) {
            if (!siteUrl.startsWith("https://"))
                throw new IllegalArgumentException("SITE_URL precisa usar HTTPS fora do computador local.");
            if (webhookSecret == null)
                throw new IllegalArgumentException(
                        "MERCADOPAGO_WEBHOOK_SECRET obrigatório quando o site está publicado.");
        }
        if (!apiUrl.startsWith("https://")
                && !PaymentSettings.local(URI.create(apiUrl).getHost()))
            throw new IllegalArgumentException("MERCADOPAGO_API_URL precisa usar HTTPS.");
    }

    public boolean published() {
        return siteUrl.startsWith("https://");
    }

    private static String origin(String value, String name) {
        Objects.requireNonNull(value, name);
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(name + " inválido.");
        }
        if ((!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || (!uri.getPath().isEmpty() && !uri.getPath().equals("/")))
            throw new IllegalArgumentException(name + " deve ser um endereço HTTP ou HTTPS sem caminho.");
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    @Override
    public String toString() {
        return "MercadoPagoSettings[siteUrl=" + siteUrl + ", apiUrl=" + apiUrl + ", webhook=" + (webhookSecret != null)
                + "]";
    }
}
