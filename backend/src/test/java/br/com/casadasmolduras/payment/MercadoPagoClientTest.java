package br.com.casadasmolduras.payment;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.MercadoPagoSettings;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MercadoPagoClientTest {
    HttpServer server;
    String api;
    final List<String> requests = new ArrayList<>();
    volatile String lastBody;
    volatile String lastAuthorization;
    volatile String lastIdempotency;
    volatile int status = 200;
    volatile String response = "{}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
                lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
                lastIdempotency = exchange.getRequestHeaders().getFirst("X-Idempotency-Key");
                lastBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        api = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    MercadoPagoClient client(String site) {
        return new MercadoPagoClient(new MercadoPagoSettings("TEST-token", "segredo", site, api));
    }

    @Test
    void localPreferenceHasReturnAddressExpiryAndNoNotification() throws IOException {
        response =
                "{\"id\":\"pref-1\",\"init_point\":\"https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=pref-1\"}";
        String url = client("http://127.0.0.1:5173")
                .createPreference(new MercadoPagoApi.PreferenceRequest(
                        "pedido-9",
                        "Pedido #9 - Casa das Molduras",
                        new BigDecimal("89.90"),
                        Instant.parse("2026-12-16T22:00:00Z"),
                        "http://127.0.0.1:5173/pagamento/9"));
        assertEquals("https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=pref-1", url);
        assertEquals(List.of("POST /checkout/preferences"), requests);
        assertEquals("Bearer TEST-token", lastAuthorization);
        JsonObject body = JsonParser.parseString(lastBody).getAsJsonObject();
        assertEquals("pedido-9", body.get("external_reference").getAsString());
        JsonObject item = body.getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(new BigDecimal("89.90"), item.get("unit_price").getAsBigDecimal());
        assertEquals(1, item.get("quantity").getAsInt());
        assertEquals("BRL", item.get("currency_id").getAsString());
        assertEquals(
                "http://127.0.0.1:5173/pagamento/9",
                body.getAsJsonObject("back_urls").get("success").getAsString());
        assertTrue(body.get("expires").getAsBoolean());
        assertEquals(
                "2026-12-16T19:00:00.000-03:00", body.get("expiration_date_to").getAsString());
        assertFalse(body.has("notification_url"));
        assertFalse(body.has("auto_return"));
        assertEquals(
                "ticket",
                body.getAsJsonObject("payment_methods")
                        .getAsJsonArray("excluded_payment_types")
                        .get(0)
                        .getAsJsonObject()
                        .get("id")
                        .getAsString());
    }

    @Test
    void publishedPreferenceAsksForNotificationsAndAutomaticReturn() throws IOException {
        response = "{\"init_point\":\"https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=pref-2\"}";
        client("https://casadasmolduras.com.br")
                .createPreference(new MercadoPagoApi.PreferenceRequest(
                        "pedido-3",
                        "Pedido #3",
                        BigDecimal.TEN,
                        Instant.now(),
                        "https://casadasmolduras.com.br/pagamento/3"));
        JsonObject body = JsonParser.parseString(lastBody).getAsJsonObject();
        assertEquals(
                "https://casadasmolduras.com.br/api/payments/mercadopago/webhook",
                body.get("notification_url").getAsString());
        assertEquals("approved", body.get("auto_return").getAsString());
    }

    @Test
    void readsPaymentsAndSearches() throws IOException {
        response =
                "{\"id\":123456789,\"status\":\"approved\",\"status_detail\":\"accredited\",\"external_reference\":\"pedido-9\",\"transaction_amount\":89.9,\"currency_id\":\"BRL\",\"payment_type_id\":\"credit_card\",\"payment_method_id\":\"master\"}";
        var payment = client("http://127.0.0.1:5173").payment("123456789");
        assertEquals("123456789", payment.id());
        assertEquals("approved", payment.status());
        assertEquals(0, new BigDecimal("89.90").compareTo(payment.amount()));
        assertEquals("credit_card", payment.paymentType());
        response = "{\"results\":[" + response + "]}";
        var found = client("http://127.0.0.1:5173").search("pedido-9");
        assertEquals(1, found.size());
        assertEquals(
                "GET /v1/payments/search?external_reference=pedido-9&sort=date_created&criteria=desc&limit=50",
                requests.get(1));
    }

    @Test
    void errorsBecomeIOExceptionsWithoutTheToken() {
        status = 401;
        response = "{\"message\":\"invalid access token\"}";
        var error = assertThrows(
                IOException.class, () -> client("http://127.0.0.1:5173").payment("1"));
        assertFalse(error.getMessage().contains("TEST-token"));
        status = 200;
        response = "{\"id\":\"x\",\"transaction_amount\":1}";
        assertThrows(IOException.class, () -> client("http://127.0.0.1:5173").payment("1"));
        response = "{\"init_point\":\"http://inseguro\"}";
        assertThrows(
                IOException.class,
                () -> client("http://127.0.0.1:5173")
                        .createPreference(new MercadoPagoApi.PreferenceRequest(
                                "pedido-1",
                                "Pedido #1",
                                BigDecimal.ONE,
                                Instant.now(),
                                "http://127.0.0.1:5173/pagamento/1")));
    }

    @Test
    void refundSendsAmountAndOwnIdempotencyKeyAndReadsStatus() throws IOException {
        response = "{\"id\":5551,\"payment_id\":123,\"amount\":89.9,\"status\":\"approved\"}";
        var refund = client("http://127.0.0.1:5173")
                .refund("123", new BigDecimal("89.90"), "3f2504e0-4f89-41d3-9a0c-0305e82c3301");
        assertEquals(new MercadoPagoApi.Refund("5551", "approved"), refund);
        assertEquals("POST /v1/payments/123/refunds", requests.getFirst());
        assertEquals("3f2504e0-4f89-41d3-9a0c-0305e82c3301", lastIdempotency);
        assertEquals(
                new BigDecimal("89.90"),
                JsonParser.parseString(lastBody).getAsJsonObject().get("amount").getAsBigDecimal());
        assertEquals("Bearer TEST-token", lastAuthorization);

        response = "{\"id\":5551,\"status\":\"in_process\"}";
        assertEquals(
                new MercadoPagoApi.Refund("5551", "in_process"),
                client("http://127.0.0.1:5173").refund("123", "5551"));
        assertEquals("GET /v1/payments/123/refunds/5551", requests.get(1));

        status = 400;
        response = "{\"message\":\"Invalid payment status to refund\"}";
        var refused = assertThrows(
                MercadoPagoException.class,
                () -> client("http://127.0.0.1:5173").refund("123", BigDecimal.ONE, "chave"));
        assertTrue(refused.refused());
        status = 503;
        var unavailable = assertThrows(
                MercadoPagoException.class,
                () -> client("http://127.0.0.1:5173").refund("123", BigDecimal.ONE, "chave"));
        assertFalse(unavailable.refused());
        status = 200;
        response = "{\"status\":\"approved\"}";
        assertThrows(IOException.class, () -> client("http://127.0.0.1:5173").refund("123", "5551"));
    }
}
