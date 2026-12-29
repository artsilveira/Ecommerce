package br.com.casadasmolduras.config;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.net.URI;
import java.util.function.Function;

public record StoreNotificationSettings(String recipient, String siteUrl) {
    public StoreNotificationSettings {
        if (recipient == null || !valid(recipient))
            throw new IllegalArgumentException("STORE_NOTIFICATION_EMAIL inválido.");
        if (siteUrl != null) {
            URI uri;
            try {
                uri = URI.create(siteUrl);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("SITE_URL inválido.");
            }
            if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null)
                throw new IllegalArgumentException("SITE_URL inválido.");
            siteUrl = siteUrl.replaceAll("/+$", "");
        }
    }

    public static StoreNotificationSettings fromEnvironment(MailSettings mail) {
        return fromEnvironment(System::getenv, mail);
    }

    static StoreNotificationSettings fromEnvironment(Function<String, String> environment, MailSettings mail) {
        String recipient = environment.apply("STORE_NOTIFICATION_EMAIL");
        String site = environment.apply("SITE_URL");
        return new StoreNotificationSettings(
                recipient == null || recipient.isBlank() ? mail.sender().getAddress() : recipient.strip(),
                site == null || site.isBlank() ? null : site.strip());
    }

    public String link(String hash) {
        return siteUrl == null ? null : siteUrl + "/" + hash;
    }

    private static boolean valid(String value) {
        if (value.chars().anyMatch(c -> c == '\r' || c == '\n')) return false;
        try {
            InternetAddress address = new InternetAddress(value, true);
            return address.getPersonal() == null && address.getAddress().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
        } catch (AddressException exception) {
            return false;
        }
    }
}
