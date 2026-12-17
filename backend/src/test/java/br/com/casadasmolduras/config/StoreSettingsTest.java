package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class StoreSettingsTest {
    @Test
    void defaultsComeFromStoreProperties() {
        StoreSettings settings = StoreSettings.load(Map.<String, String>of()::get);
        assertEquals("Casa das Molduras", settings.name());
        assertEquals("Seus momentos, nossa arte.", settings.tagline());
        assertEquals("Rua das Artes, 120, Centro, Cidade Modelo — endereço de demonstração.", settings.address());
        assertEquals("atendimento@casadasmolduras.example", settings.email());
        assertNull(settings.whatsappUrl());
        assertNull(settings.instagramUrl());
        assertNull(settings.mapUrl());
        assertNull(settings.phoneUrl());
        assertTrue(settings.demo());
        assertNull(settings.legalName());
        assertNull(settings.document());
        assertEquals(9, settings.faq().size());
        assertEquals("A medida inclui a moldura?", settings.faq().getFirst().question());
    }

    @Test
    void environmentOverridesFileValues() {
        StoreSettings settings = StoreSettings.load(Map.of(
                "STORE_WHATSAPP_URL",
                "https://wa.me/5500000000000",
                "STORE_HOURS",
                "Todos os dias, 10h às 16h.",
                "STORE_PHONE_URL",
                "tel:+5500000000000",
                "STORE_INSTAGRAM_URL",
                " ")::get);
        assertEquals("https://wa.me/5500000000000", settings.whatsappUrl());
        assertEquals("Todos os dias, 10h às 16h.", settings.hours());
        assertEquals("tel:+5500000000000", settings.phoneUrl());
        assertNull(settings.instagramUrl());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"javascript:alert(1)", "http://wa.me/55", "https://wa.me.example/55", "https://wa.me/55 00"})
    void unsafeContactLinksAreRejected(String url) {
        assertThrows(IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_WHATSAPP_URL", url)::get));
    }

    @Test
    void invalidEmailAndPhoneAreRejected() {
        assertThrows(
                IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_EMAIL", "sem-arroba")::get));
        assertThrows(
                IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_PHONE_URL", "tel:abc")::get));
        assertThrows(IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_NAME", " ")::get));
    }

    @ParameterizedTest
    @CsvSource({
        "52998224725,529.982.247-25",
        "529.982.247-25,529.982.247-25",
        "11222333000181,11.222.333/0001-81",
        "11.222.333/0001-81,11.222.333/0001-81",
        "12.abc.345/01de-35,12.ABC.345/01DE-35"
    })
    void sellerDocumentIsValidatedAndFormatted(String document, String formatted) {
        assertEquals(
                formatted,
                StoreSettings.load(Map.of("STORE_DOCUMENT", document)::get).document());
    }

    @ParameterizedTest
    @ValueSource(strings = {"52998224724", "11111111111", "11222333000182", "12ABC34501DE36", "123", "CPF 52998224725"})
    void invalidSellerDocumentIsRejected(String document) {
        assertThrows(IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_DOCUMENT", document)::get));
    }

    static final Map<String, String> REAL_STORE = Map.of(
            "STORE_DEMO", "false",
            "STORE_LEGAL_NAME", "Molduras Exemplo Ltda",
            "STORE_DOCUMENT", "11222333000181",
            "STORE_ADDRESS", "Rua Exemplo, 10, Centro",
            "STORE_EMAIL", "contato@loja.test");

    @Test
    void realStoreNeedsSellerIdentity() {
        assertThrows(IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_DEMO", "false")::get));
        assertThrows(IllegalArgumentException.class, () -> StoreSettings.load(Map.of("STORE_DEMO", "sim")::get));
        StoreSettings settings = StoreSettings.load(REAL_STORE::get);
        assertFalse(settings.demo());
        assertEquals("Molduras Exemplo Ltda", settings.legalName());
        assertEquals("Rua Exemplo, 10, Centro", settings.address());
    }

    @Test
    void realStoreNeverShowsDemoContacts() {
        for (String missing : new String[] {"STORE_ADDRESS", "STORE_EMAIL"}) {
            Map<String, String> environment = new HashMap<>(REAL_STORE);
            environment.remove(missing);
            assertThrows(IllegalArgumentException.class, () -> StoreSettings.load(environment::get));
        }
        StoreSettings settings = StoreSettings.load(REAL_STORE::get);
        assertNull(settings.phone());
        assertNull(settings.hours());
        assertEquals("Seus momentos, nossa arte.", settings.tagline());
        assertEquals(9, settings.faq().size());
    }

    @Test
    void demoStoreOnlyRunsOnLocalAddresses() {
        StoreSettings demo = StoreSettings.load(Map.<String, String>of()::get);
        AuthSettings local = new AuthSettings("http://127.0.0.1:5173", false);
        AuthSettings published = new AuthSettings("https://loja.example.com", true);
        demo.requirePublishable(new ServerSettings("127.0.0.1", 8080), local);
        assertThrows(
                IllegalStateException.class,
                () -> demo.requirePublishable(new ServerSettings("127.0.0.1", 8080), published));
        assertThrows(
                IllegalStateException.class, () -> demo.requirePublishable(new ServerSettings("0.0.0.0", 8080), local));
        StoreSettings real = StoreSettings.load(REAL_STORE::get);
        real.requirePublishable(new ServerSettings("127.0.0.1", 8080), published);
    }
}
