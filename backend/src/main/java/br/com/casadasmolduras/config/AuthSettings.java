package br.com.casadasmolduras.config;

import java.net.URI;

public record AuthSettings(String appOrigin, boolean secureCookie) {
    public AuthSettings {
        if (appOrigin == null) throw new IllegalArgumentException("Origem obrigatória.");
        URI uri = URI.create(appOrigin);
        if ((!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || (!uri.getPath().isEmpty() && !uri.getPath().equals("/"))
                || uri.getPort() > 65535) {
            throw new IllegalArgumentException("APP_ORIGIN deve ser uma origem HTTP ou HTTPS.");
        }
        if ("https".equals(uri.getScheme()) && !secureCookie) {
            throw new IllegalArgumentException("Origem HTTPS exige cookie Secure.");
        }
        if (appOrigin.endsWith("/")) appOrigin = appOrigin.substring(0, appOrigin.length() - 1);
    }

    public static AuthSettings fromEnvironment() {
        String origin = System.getenv().getOrDefault("APP_ORIGIN", "http://127.0.0.1:8080");
        String secure = System.getenv().getOrDefault("COOKIE_SECURE", Boolean.toString(origin.startsWith("https://")));
        if (!secure.equals("true") && !secure.equals("false")) {
            throw new IllegalArgumentException("COOKIE_SECURE aceita true ou false.");
        }
        return new AuthSettings(origin, Boolean.parseBoolean(secure));
    }
}
