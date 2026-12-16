package br.com.casadasmolduras.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PaymentSettingsTest {
    private static final ServerSettings LOCAL_SERVER = new ServerSettings("127.0.0.1", 8080);
    private static final AuthSettings LOCAL_SITE = new AuthSettings("http://127.0.0.1:5173", false);

    @Test
    void simulationIsTheDefaultOnALocalSite() {
        assertEquals(
                PaymentSettings.Mode.SIMULATED,
                PaymentSettings.from(name -> null, LOCAL_SERVER, LOCAL_SITE).mode());
        assertEquals(
                PaymentSettings.Mode.SIMULATED,
                PaymentSettings.from(Map.of("PAYMENT_MODE", "SIMULATED")::get, LOCAL_SERVER, LOCAL_SITE)
                        .mode());
        assertEquals(
                PaymentSettings.Mode.SIMULATED,
                PaymentSettings.from(
                                name -> null,
                                new ServerSettings("localhost", 8080),
                                new AuthSettings("http://localhost:5173", false))
                        .mode());
    }

    @Test
    void simulationRefusesAPublicSiteOrAnOpenServer() {
        assertThrows(
                IllegalStateException.class,
                () -> PaymentSettings.from(
                        name -> null, LOCAL_SERVER, new AuthSettings("https://casadasmolduras.com.br", true)));
        assertThrows(
                IllegalStateException.class,
                () -> PaymentSettings.from(name -> null, new ServerSettings("0.0.0.0", 8080), LOCAL_SITE));
        assertThrows(
                IllegalStateException.class,
                () -> PaymentSettings.from(name -> null, new ServerSettings("192.168.0.10", 8080), LOCAL_SITE));
        assertThrows(
                IllegalStateException.class,
                () -> PaymentSettings.from(
                        name -> null, LOCAL_SERVER, new AuthSettings("http://127.0.0.1.example.com", false)));
    }

    @Test
    void unknownModeIsRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> PaymentSettings.from(Map.of("PAYMENT_MODE", "REAL")::get, LOCAL_SERVER, LOCAL_SITE));
        assertThrows(
                IllegalArgumentException.class,
                () -> PaymentSettings.from(Map.of("PAYMENT_MODE", "simulated")::get, LOCAL_SERVER, LOCAL_SITE));
    }

    @Test
    void onlyLoopbackHostsCountAsLocal() {
        for (String host : new String[] {"localhost", "LOCALHOST", "127.0.0.1", "127.1.2.3", "::1", "[::1]"})
            assertTrue(PaymentSettings.local(host), host);
        for (String host :
                new String[] {null, "0.0.0.0", "10.0.0.1", "127.0.0.1.nip.io", "128.0.0.1", "127.0.0.256", "::"})
            assertFalse(PaymentSettings.local(host), String.valueOf(host));
    }

    @Test
    void mercadoPagoNeedsTheAccessTokenAndUsesTheSiteForReturns() {
        assertThrows(
                IllegalArgumentException.class,
                () -> PaymentSettings.from(Map.of("PAYMENT_MODE", "MERCADO_PAGO")::get, LOCAL_SERVER, LOCAL_SITE));
        var settings = PaymentSettings.from(
                Map.of("PAYMENT_MODE", "MERCADO_PAGO", "MERCADOPAGO_ACCESS_TOKEN", "TEST-1")::get,
                LOCAL_SERVER,
                LOCAL_SITE);
        assertEquals(PaymentSettings.Mode.MERCADO_PAGO, settings.mode());
        assertEquals("http://127.0.0.1:5173", settings.mercadoPago().siteUrl());
        assertEquals("https://api.mercadopago.com", settings.mercadoPago().apiUrl());
        assertFalse(settings.mercadoPago().published());
        assertFalse(settings.mercadoPago().toString().contains("TEST-1"));
    }

    @Test
    void publishedMercadoPagoNeedsHttpsAndTheWebhookSecret() {
        var publicSite = new AuthSettings("https://casadasmolduras.com.br", true);
        var server = new ServerSettings("127.0.0.1", 8080);
        assertThrows(
                IllegalArgumentException.class,
                () -> PaymentSettings.from(
                        Map.of("PAYMENT_MODE", "MERCADO_PAGO", "MERCADOPAGO_ACCESS_TOKEN", "APP_USR-1")::get,
                        server,
                        publicSite));
        assertThrows(
                IllegalArgumentException.class,
                () -> PaymentSettings.from(
                        Map.of(
                                "PAYMENT_MODE", "MERCADO_PAGO",
                                "MERCADOPAGO_ACCESS_TOKEN", "APP_USR-1",
                                "MERCADOPAGO_WEBHOOK_SECRET", "segredo",
                                "SITE_URL", "http://casadasmolduras.com.br")::get,
                        server,
                        publicSite));
        var settings = PaymentSettings.from(
                Map.of(
                        "PAYMENT_MODE", "MERCADO_PAGO",
                        "MERCADOPAGO_ACCESS_TOKEN", "APP_USR-1",
                        "MERCADOPAGO_WEBHOOK_SECRET", "segredo")::get,
                new ServerSettings("0.0.0.0", 8080),
                publicSite);
        assertTrue(settings.mercadoPago().published());
        assertThrows(
                IllegalArgumentException.class,
                () -> PaymentSettings.from(
                        Map.of(
                                "PAYMENT_MODE", "MERCADO_PAGO",
                                "MERCADOPAGO_ACCESS_TOKEN", "APP_USR-1",
                                "MERCADOPAGO_API_URL", "http://api.exemplo.test")::get,
                        server,
                        LOCAL_SITE));
    }
}
