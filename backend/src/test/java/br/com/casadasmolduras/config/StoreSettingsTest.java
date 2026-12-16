package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
}
