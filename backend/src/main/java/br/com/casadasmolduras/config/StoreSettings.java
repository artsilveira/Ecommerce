package br.com.casadasmolduras.config;

import br.com.casadasmolduras.model.Texts;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;

public record StoreSettings(
        String name,
        String legalName,
        String document,
        boolean demo,
        String tagline,
        String description,
        String email,
        String address,
        String phone,
        String phoneUrl,
        String whatsappUrl,
        String instagramUrl,
        String mapUrl,
        String hours,
        List<Faq> faq) {
    public static final int MAX_FAQ = 30;

    public record Faq(String question, String answer) {
        public Faq {
            question = Texts.line(question, 200);
            answer = Texts.line(answer, 1000);
        }
    }

    public StoreSettings {
        name = Texts.line(name, 100);
        legalName = optional(legalName, 150);
        document = TaxId.format(optional(document, 30));
        tagline = optional(tagline, 150);
        description = optional(description, 1000);
        address = optional(address, 300);
        phone = optional(phone, 40);
        hours = optional(hours, 300);
        email = optional(email, 254);
        if (email != null && !email.matches("[^\\s@<>\"]+@[^\\s@<>\"]+\\.[^\\s@<>\"]+"))
            throw new IllegalArgumentException("Email da loja inválido.");
        phoneUrl = optional(phoneUrl, 40);
        if (phoneUrl != null && !phoneUrl.matches("tel:\\+?[0-9]{8,15}"))
            throw new IllegalArgumentException("Telefone da loja inválido.");
        whatsappUrl = url(whatsappUrl, "https://wa.me/");
        instagramUrl = url(instagramUrl, "https://www.instagram.com/");
        mapUrl = url(mapUrl, "https://");
        if (faq == null || faq.size() > MAX_FAQ) throw new IllegalArgumentException("FAQ inválido.");
        faq = List.copyOf(faq);
        if (!demo && (legalName == null || document == null || address == null || email == null))
            throw new IllegalArgumentException(
                    "Com STORE_DEMO=false, informe STORE_LEGAL_NAME, STORE_DOCUMENT, STORE_ADDRESS e STORE_EMAIL.");
    }

    public static StoreSettings load() {
        return load(System::getenv);
    }

    public static StoreSettings fromEnvironment(ServerSettings server, AuthSettings auth) {
        StoreSettings settings = load();
        settings.requirePublishable(server, auth);
        return settings;
    }

    void requirePublishable(ServerSettings server, AuthSettings auth) {
        if (demo
                && (!PaymentSettings.local(server.host())
                        || !PaymentSettings.local(URI.create(auth.appOrigin()).getHost())))
            throw new IllegalStateException(
                    "A loja de demonstração só funciona com APP_HOST e APP_ORIGIN locais. Use STORE_DEMO=false com os dados do vendedor antes de publicar.");
    }

    static StoreSettings load(Function<String, String> environment) {
        Properties properties = new Properties();
        try (InputStream stream = StoreSettings.class.getResourceAsStream("/store.properties")) {
            if (stream == null) throw new IllegalStateException("Arquivo store.properties não encontrado.");
            properties.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        Function<String, String> value = key -> {
            String override = environment.apply(key.toUpperCase(Locale.ROOT).replace('.', '_'));
            return override != null ? override : properties.getProperty(key);
        };
        List<Faq> faq = new ArrayList<>();
        for (int index = 1; index <= MAX_FAQ; index++) {
            String question = value.apply("faq." + index + ".question"),
                    answer = value.apply("faq." + index + ".answer");
            if (question == null && answer == null) break;
            faq.add(new Faq(question, answer));
        }
        boolean demo = demo(value.apply("store.demo"));
        Function<String, String> contact = demo
                ? value
                : key -> environment.apply(key.toUpperCase(Locale.ROOT).replace('.', '_'));
        return new StoreSettings(
                value.apply("store.name"),
                value.apply("store.legal_name"),
                value.apply("store.document"),
                demo,
                value.apply("store.tagline"),
                value.apply("store.description"),
                contact.apply("store.email"),
                contact.apply("store.address"),
                contact.apply("store.phone"),
                contact.apply("store.phone_url"),
                contact.apply("store.whatsapp_url"),
                contact.apply("store.instagram_url"),
                contact.apply("store.map_url"),
                contact.apply("store.hours"),
                faq);
    }

    private static boolean demo(String value) {
        if (value == null || value.strip().equals("true")) return true;
        if (value.strip().equals("false")) return false;
        throw new IllegalArgumentException("STORE_DEMO aceita true ou false.");
    }

    private static String optional(String value, int max) {
        return value == null || value.isBlank() || value.strip().equals("null") ? null : Texts.line(value, max);
    }

    private static String url(String value, String prefix) {
        String text = optional(value, 500);
        if (text != null && (!text.startsWith(prefix) || !text.matches("https://[^\\s\"'<>\\\\]+")))
            throw new IllegalArgumentException("Endereço inválido: " + prefix);
        return text;
    }
}
