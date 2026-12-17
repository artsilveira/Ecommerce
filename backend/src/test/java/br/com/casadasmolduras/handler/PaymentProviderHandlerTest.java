package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.config.PaymentSettings;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.payment.UnavailablePaymentGateway;
import br.com.casadasmolduras.repository.OrderRepository;
import br.com.casadasmolduras.repository.PaymentRepository;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentProviderHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final String SECRET = "segredo-de-teste";
    static final String SIGNATURE =
            "ts=1742505638683,v1=5023cbe9cab59a771f066474fc4889f3def17cc04e05e8c531946c6b4d61cbe2";
    static final String REQUEST_ID = "bb56a2f1-6aae-46ac-982e-9dcd3581d08e";
    static final AuthenticationService AUTH =
            new AuthenticationService(
                    new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC()) {
                @Override
                public RegisteredUser currentUser(String token) {
                    if (!TOKEN.equals(token)) throw new AuthenticationException();
                    return new RegisteredUser(7, "Cliente", "cliente@exemplo.test", "CUSTOMER");
                }
            };
    static final OrderRepository ORDERS =
            new OrderRepository(new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00")));
    static final PaymentRepository PAYMENTS = new PaymentRepository(ORDERS, new UnavailablePaymentGateway());

    final List<String> calls = new ArrayList<>();
    volatile boolean down;
    HttpServer server;
    HttpClient client;
    String base;

    class Checkout extends MercadoPagoCheckout {
        Checkout() {
            super(null, PAYMENTS, ORDERS, null, null, null, "http://127.0.0.1:5173");
        }

        @Override
        public String start(long userId, long orderId) {
            calls.add("start " + userId + " " + orderId);
            return "https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=teste";
        }

        @Override
        public OrderDetail sync(long userId, long orderId) {
            calls.add("sync " + userId + " " + orderId);
            return null;
        }

        @Override
        public void notified(String paymentId) throws IOException {
            if (down) throw new IOException("fora do ar");
            calls.add("notified " + paymentId);
        }
    }

    @BeforeEach
    void setup() throws Exception {
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var checkout = new Checkout();
        var guard = new SessionGuard(AUTH, new AuthSettings(base, false));
        server.createContext("/api/orders", new PaymentHandler(PAYMENTS, guard, checkout));
        server.createContext(
                "/api/payments", new PaymentProviderHandler(PaymentSettings.Mode.MERCADO_PAGO, checkout, SECRET));
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, boolean auth, String... headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + path));
        if (auth)
            builder.header("Cookie", "casa_session=" + TOKEN)
                    .header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN))
                    .header("Origin", base);
        if (headers.length > 0) builder.headers(headers);
        return client.send(
                builder.method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> webhook(String query, String signature) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + "/api/payments/mercadopago/webhook?" + query))
                .header("Content-Type", "application/json")
                .header("x-request-id", REQUEST_ID);
        if (signature != null) builder.header("x-signature", signature);
        return client.send(
                builder.POST(HttpRequest.BodyPublishers.ofString("{\"type\":\"payment\",\"data\":{\"id\":\"123456\"}}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void settingsTellTheSiteWhichProviderIsActive() throws Exception {
        var response = send("/api/payments/settings", "GET", false);
        assertEquals(200, response.statusCode());
        assertEquals("{\"provider\":\"MERCADO_PAGO\"}", response.body());
        assertEquals(405, send("/api/payments/settings", "POST", false).statusCode());
    }

    @Test
    void customerStartsCheckoutAndSimulationIsGone() throws Exception {
        var response = send("/api/orders/9/payments/checkout", "POST", true);
        assertEquals(201, response.statusCode());
        assertEquals(
                "https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=teste",
                JsonParser.parseString(response.body())
                        .getAsJsonObject()
                        .get("checkoutUrl")
                        .getAsString());
        assertEquals(200, send("/api/orders/9/payments/sync", "POST", true).statusCode());
        assertEquals(List.of("start 7 9", "sync 7 9"), calls);
        assertEquals(404, send("/api/orders/9/payments/simulate", "POST", true).statusCode());
        assertEquals(401, send("/api/orders/9/payments/checkout", "POST", false).statusCode());
        assertEquals(
                403,
                send(
                                "/api/orders/9/payments/checkout",
                                "POST",
                                false,
                                "Cookie",
                                "casa_session=" + TOKEN,
                                "Origin",
                                base)
                        .statusCode());
    }

    @Test
    void signedNotificationIsProcessed() throws Exception {
        assertEquals(200, webhook("data.id=123456&type=payment", SIGNATURE).statusCode());
        assertEquals(List.of("notified 123456"), calls);
    }

    @Test
    void unsignedOrTamperedNotificationIsRejected() throws Exception {
        assertEquals(401, webhook("data.id=123456&type=payment", null).statusCode());
        assertEquals(401, webhook("data.id=999999&type=payment", SIGNATURE).statusCode());
        assertEquals(
                400, webhook("data.id=123456&data.id=1&type=payment", SIGNATURE).statusCode());
        assertTrue(calls.isEmpty());
    }

    @Test
    void otherTopicsAreAcknowledgedAndOutagesAskForRetry() throws Exception {
        assertEquals(200, webhook("id=55&topic=merchant_order", null).statusCode());
        assertEquals(200, webhook("data.id=55&type=plan", null).statusCode());
        assertTrue(calls.isEmpty());
        down = true;
        assertEquals(502, webhook("data.id=123456&type=payment", SIGNATURE).statusCode());
    }

    @Test
    void webhookDoesNotExistWithoutSecret() throws Exception {
        server.removeContext("/api/payments");
        server.createContext("/api/payments", new PaymentProviderHandler(PaymentSettings.Mode.SIMULATED, null, null));
        assertEquals(404, webhook("data.id=123456&type=payment", SIGNATURE).statusCode());
        assertEquals(
                "{\"provider\":\"SIMULATED\"}",
                send("/api/payments/settings", "GET", false).body());
    }
}
