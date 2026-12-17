package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.*;
import br.com.casadasmolduras.security.*;
import br.com.casadasmolduras.service.*;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrderHandlerTest {
    static final String TOKEN = SessionTokens.create(), UNVERIFIED = SessionTokens.create();
    static final String BODY =
            "{\"items\":[{\"variantId\":1,\"quantity\":2}],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\" Cliente \"}";
    static final String REVIEW = "a".repeat(64);
    static final CheckoutSettings SETTINGS = new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"));
    static final AuthenticationService AUTH =
            new AuthenticationService(
                    new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC()) {
                @Override
                public RegisteredUser currentUser(String token) {
                    if (UNVERIFIED.equals(token))
                        return new RegisteredUser(8, "Nova", "nova@exemplo.test", "CUSTOMER", false);
                    if (!TOKEN.equals(token)) throw new AuthenticationException();
                    return new RegisteredUser(7, "Cliente", "cliente@exemplo.test", "CUSTOMER");
                }
            };
    HttpServer server;
    HttpClient client;
    String base;
    Orders orders;

    @BeforeEach
    void setup() throws Exception {
        orders = new Orders();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var handler = new OrderHandler(orders, new SessionGuard(AUTH, new AuthSettings(base, false)), SETTINGS);
        server.createContext("/api/checkout", handler);
        server.createContext("/api/orders", handler);
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, boolean authenticated, String... headers)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        if (authenticated)
            builder.header("Cookie", "casa_session=" + TOKEN).header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN));
        if (headers.length > 0) builder.headers(headers);
        return client.send(
                builder.method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void unverifiedEmailReviewsButCannotPlaceOrder() throws Exception {
        String body = BODY.substring(0, BODY.length() - 1) + ",\"reviewHash\":\"" + REVIEW + "\"}";
        var created = client.send(
                HttpRequest.newBuilder(URI.create(base + "/api/orders"))
                        .header("Content-Type", "application/json")
                        .header("Cookie", "casa_session=" + UNVERIFIED)
                        .header("X-CSRF-Token", SessionTokens.csrfToken(UNVERIFIED))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(403, created.statusCode());
        assertTrue(created.body().contains("EMAIL_NOT_VERIFIED"));
        assertEquals(0, orders.userId);
    }

    @Test
    void reviewUsesAuthenticatedUserAndNormalizedRequest() throws Exception {
        var result = send("/api/checkout/review", "POST", BODY, true);
        assertEquals(200, result.statusCode());
        assertEquals(7, orders.userId);
        assertEquals("Cliente", orders.request.recipientName());
        assertTrue(result.body().contains("139.80"));
        assertEquals("no-store", result.headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void creationRequiresReviewAndCanonicalUuidAndDistinguishesReplay() throws Exception {
        String body = BODY.substring(0, BODY.length() - 1) + ",\"reviewHash\":\"" + REVIEW + "\"}";
        assertEquals(400, send("/api/orders", "POST", body, true).statusCode());
        assertEquals(
                400,
                send("/api/orders", "POST", body, true, "Idempotency-Key", "1-1-1-1-1")
                        .statusCode());
        assertEquals(
                201,
                send(
                                "/api/orders",
                                "POST",
                                body,
                                true,
                                "Idempotency-Key",
                                UUID.randomUUID().toString())
                        .statusCode());
        orders.replay = true;
        var response = send(
                "/api/orders",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
        assertEquals(200, response.statusCode());
        assertEquals("/api/orders/9", response.headers().firstValue("Location").orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"items\":[],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\"Cliente\"}",
                "{\"items\":[{\"variantId\":1,\"quantity\":1.0}],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\"Cliente\"}",
                "{\"items\":[{\"variantId\":1,\"quantity\":100}],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\"Cliente\"}",
                "{\"items\":[{\"variantId\":1,\"quantity\":1},{\"variantId\":1,\"quantity\":1}],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\"Cliente\"}",
                "{\"items\":[{\"variantId\":1,\"quantity\":1,\"unitPrice\":0.01}],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\"Cliente\"}",
                "{\"items\":[{\"variantId\":1,\"quantity\":1}],\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\"Cliente\",\"userId\":9}"
            })
    void rejectsInvalidAndUntrustedFields(String body) throws Exception {
        assertEquals(400, send("/api/checkout/review", "POST", body, true).statusCode());
        assertNull(orders.request);
    }

    @Test
    void rejectsDuplicateFieldsTrailingJsonAndOversizedBodies() throws Exception {
        assertEquals(
                400,
                send(
                                "/api/checkout/review",
                                "POST",
                                BODY.replace("\"quantity\":2", "\"quantity\":2,\"quantity\":1"),
                                true)
                        .statusCode());
        assertEquals(
                400, send("/api/checkout/review", "POST", BODY + " {}", true).statusCode());
        assertEquals(
                413,
                send("/api/checkout/review", "POST", " ".repeat(32769), true).statusCode());
    }

    @Test
    void deliveryRequiresServedZoneAndAddress() throws Exception {
        assertEquals(
                400,
                send("/api/checkout/review", "POST", BODY.replace("PICKUP", "DELIVERY"), true)
                        .statusCode());
        String delivery = BODY.substring(0, BODY.length() - 1).replace("PICKUP", "DELIVERY")
                + ",\"deliveryZone\":\"CENTRAL\",\"deliveryAddress\":\"Rua das Artes, 120\"}";
        assertEquals(200, send("/api/checkout/review", "POST", delivery, true).statusCode());
        assertEquals(
                400,
                send("/api/checkout/review", "POST", delivery.replace("CENTRAL", "OUTSIDE"), true)
                        .statusCode());
        assertEquals(
                400,
                send("/api/checkout/review", "POST", delivery.replace("DELIVERY", "PICKUP"), true)
                        .statusCode());
    }

    @Test
    void requiresSessionCsrfAndTrustedOrigin() throws Exception {
        assertEquals(401, send("/api/checkout/review", "POST", BODY, false).statusCode());
        var request = HttpRequest.newBuilder(URI.create(base + "/api/checkout/review"))
                .header("Cookie", "casa_session=" + TOKEN)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(BODY))
                .build();
        assertEquals(
                403, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(
                403,
                send("/api/checkout/review", "POST", BODY, true, "Origin", "http://foreign.invalid")
                        .statusCode());
        assertEquals(
                403,
                send("/api/orders", "GET", "", true, "Sec-Fetch-Site", "cross-site")
                        .statusCode());
    }

    @Test
    void returnsGenericInfrastructureErrorAndExplicitConflicts() throws Exception {
        orders.fail = true;
        var result = send("/api/checkout/review", "POST", BODY, true);
        assertEquals(500, result.statusCode());
        assertFalse(result.body().contains("SQL_SECRET"));
        orders.fail = false;
        orders.conflict = true;
        assertEquals(409, send("/api/checkout/review", "POST", BODY, true).statusCode());
    }

    @Test
    void validatesRoutesMethodsOwnershipAndCancelBody() throws Exception {
        assertEquals(200, send("/api/checkout/options", "GET", "", false).statusCode());
        assertEquals(405, send("/api/checkout/review", "GET", "", true).statusCode());
        assertEquals(405, send("/api/orders", "DELETE", "", true).statusCode());
        assertEquals(400, send("/api/orders/abc", "GET", "", true).statusCode());
        assertEquals(400, send("/api/orders/0", "GET", "", true).statusCode());
        assertEquals(400, send("/api/orders?userId=9", "GET", "", true).statusCode());
        assertEquals(404, send("/api/orders/1/extra", "GET", "", true).statusCode());
        assertEquals(200, send("/api/orders/9", "GET", "", true).statusCode());
        assertEquals(7, orders.userId);
        assertEquals(400, send("/api/orders/9/cancel", "POST", "{}", true).statusCode());
        assertEquals(200, send("/api/orders/9/cancel", "POST", "", true).statusCode());
    }

    @Test
    void requestHashIsCanonicalAndBindsUserFulfillmentAndSnapshot() {
        var first = new CheckoutRequest(
                List.of(new CheckoutRequest.Item(2, 1), new CheckoutRequest.Item(1, 2)),
                "PICKUP",
                " Cliente ",
                null,
                null);
        var second = new CheckoutRequest(
                List.of(new CheckoutRequest.Item(1, 2), new CheckoutRequest.Item(2, 1)),
                "PICKUP",
                "Cliente",
                null,
                null);
        assertEquals(CheckoutHashes.submission(7, first, REVIEW), CheckoutHashes.submission(7, second, REVIEW));
        assertNotEquals(CheckoutHashes.submission(7, first, REVIEW), CheckoutHashes.submission(8, first, REVIEW));
        assertNotEquals(
                CheckoutHashes.submission(7, first, REVIEW), CheckoutHashes.submission(7, first, "b".repeat(64)));
        assertEquals(new BigDecimal("0.00"), SETTINGS.shippingFee("PICKUP", null));
        assertEquals(new BigDecimal("15.00"), SETTINGS.shippingFee("DELIVERY", "CENTRAL"));
        assertEquals(new BigDecimal("25.00"), SETTINGS.shippingFee("DELIVERY", "NEIGHBORHOODS"));
    }

    static class Orders extends OrderRepository {
        long userId;
        CheckoutRequest request;
        boolean replay;
        boolean fail;
        boolean conflict;

        Orders() {
            super(SETTINGS);
        }

        @Override
        public CheckoutReview review(long userId, CheckoutRequest request) throws SQLException {
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            if (conflict) throw new ApiException(409, "INSUFFICIENT_STOCK", "Estoque insuficiente.");
            this.userId = userId;
            this.request = request;
            return new CheckoutReview(
                    List.of(),
                    request.fulfillmentMethod(),
                    request.recipientName(),
                    request.deliveryZone(),
                    request.deliveryAddress(),
                    new BigDecimal("139.80"),
                    BigDecimal.ZERO,
                    new BigDecimal("139.80"),
                    REVIEW);
        }

        OrderDetail order() {
            return new OrderDetail(
                    9,
                    "PENDING_PAYMENT",
                    "PICKUP",
                    "Cliente",
                    null,
                    null,
                    new BigDecimal("139.80"),
                    BigDecimal.ZERO,
                    new BigDecimal("139.80"),
                    "2026-12-14T12:00:00Z",
                    "2026-12-14T12:30:00Z",
                    List.of());
        }

        @Override
        public Creation create(long userId, CheckoutRequest request, String hash, UUID key) {
            this.userId = userId;
            return new Creation(order(), replay);
        }

        @Override
        public OrderDetail find(long userId, long id) {
            this.userId = userId;
            return order();
        }

        @Override
        public OrderDetail cancel(long userId, long id) {
            this.userId = userId;
            return order();
        }
    }
}
