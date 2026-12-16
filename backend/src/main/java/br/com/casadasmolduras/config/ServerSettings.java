package br.com.casadasmolduras.config;

public record ServerSettings(String host, int port) {
    public ServerSettings {
        if (host == null || host.isBlank()) throw new IllegalArgumentException("APP_HOST não pode ficar vazio.");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("APP_PORT deve estar entre 1 e 65535.");
    }

    public static ServerSettings fromEnvironment() {
        String port = System.getenv().getOrDefault("APP_PORT", "8080");
        try {
            return new ServerSettings(System.getenv().getOrDefault("APP_HOST", "127.0.0.1"), Integer.parseInt(port));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("APP_PORT deve estar entre 1 e 65535.");
        }
    }
}
