package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.SessionGuard;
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

class CustomOrderHandlerTest {
    static final String TOKEN = SessionTokens.create(),
            HASH = "a".repeat(64),
            KEY = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    static final String REVIEW = "/api/quotes/9/approval/review", APPROVAL = "/api/quotes/9/approval";
    static final String PICKUP =
            "{\"revisionNumber\":2,\"fulfillmentMethod\":\"PICKUP\",\"recipientName\":\" Bruno \",\"deliveryZone\":null,\"deliveryAddress\":null}";
    static final String DELIVERY =
            "{\"revisionNumber\":2,\"fulfillmentMethod\":\"DELIVERY\",\"recipientName\":\"Bruno\",\"deliveryZone\":\"CENTRAL\",\"deliveryAddress\":\"Rua A, 10\\r\\nCentro\"}";
    static final String APPROVE = PICKUP.replace("}", ",\"reviewHash\":\"" + HASH + "\"}");

    static class Auth extends AuthenticationService {
        String role = "CUSTOMER";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Bruno", "bruno@exemplo.test", role);
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Auth auth;
    Repository orders;
    Payments payments;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        orders = new Repository();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var guard = new SessionGuard(auth, new AuthSettings(base, false));
        payments = new Payments();
        var customer = new CustomOrderHandler(orders, payments, guard, false);
        var admin = new CustomOrderHandler(orders, payments, guard, true);
        server.createContext("/api/quotes/", customer);
        server.createContext("/api/custom-orders", customer);
        server.createContext("/api/admin/quotes/", admin);
        server.createContext("/api/admin/custom-orders", admin);
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, boolean authenticated, String... headers)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        if (authenticated)
            request.header("Cookie", "casa_session=" + TOKEN).header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN));
        if (headers.length > 0) request.headers(headers);
        return client.send(
                request.method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void reviewBindsCustomerFromSessionAndNormalizesFulfillment() throws Exception {
        assertEquals(401, send(REVIEW, "POST", PICKUP, false).statusCode());
        var result = send(REVIEW, "POST", PICKUP, true);
        assertEquals(200, result.statusCode());
        assertEquals(7, orders.user);
        assertEquals(9, orders.quote);
        assertEquals("Bruno", orders.request.recipientName());
        assertEquals(2, orders.request.revisionNumber());
        assertTrue(result.body().contains("\"depositAmount\":36.6"));
        assertEquals("no-store", result.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(200, send(REVIEW, "POST", DELIVERY, true).statusCode());
        assertEquals("Rua A, 10\nCentro", orders.request.deliveryAddress());
        assertEquals("CENTRAL", orders.request.deliveryZone());
        assertEquals(405, send(REVIEW, "GET", "", true).statusCode());
    }

    @Test
    void approvalRequiresKeyHashAndReturnsReplayStatus() throws Exception {
        assertEquals(400, send(APPROVAL, "POST", APPROVE, true).statusCode());
        assertEquals(
                400,
                send(APPROVAL, "POST", APPROVE, true, "Idempotency-Key", "not-a-uuid")
                        .statusCode());
        assertEquals(
                400,
                send(APPROVAL, "POST", PICKUP, true, "Idempotency-Key", KEY).statusCode());
        assertEquals(0, orders.calls);
        var created = send(APPROVAL, "POST", APPROVE, true, "Idempotency-Key", KEY);
        assertEquals(201, created.statusCode());
        assertEquals(UUID.fromString(KEY), orders.key);
        assertEquals(HASH, orders.hash);
        assertEquals(
                "/api/custom-orders/31",
                created.headers().firstValue("Location").orElseThrow());
        orders.replay = true;
        assertEquals(
                200,
                send(APPROVAL, "POST", APPROVE, true, "Idempotency-Key", KEY).statusCode());
    }

    @Test
    void rejectsInvalidBodies() throws Exception {
        for (String body : List.of(
                "[]",
                "null",
                "{}",
                PICKUP + "{}",
                PICKUP.replace("\"revisionNumber\":2", "\"revisionNumber\":0"),
                PICKUP.replace("\"revisionNumber\":2", "\"revisionNumber\":2.0"),
                PICKUP.replace("\"revisionNumber\":2", "\"revisionNumber\":\"2\""),
                PICKUP.replace("\"revisionNumber\":2", "\"revisionNumber\":2147483648"),
                PICKUP.replace("PICKUP", "SHIPPING"),
                PICKUP.replace("\" Bruno \"", "\" \""),
                PICKUP.replace("\"deliveryZone\":null", "\"deliveryZone\":\"CENTRAL\""),
                DELIVERY.replace("CENTRAL", "OUTSIDE"),
                DELIVERY.replace("\"Rua A, 10\\r\\nCentro\"", "null"),
                PICKUP.replace("}", ",\"total\":1}"),
                PICKUP.replace("}", ",\"userId\":3}"),
                PICKUP.replace("}", ",\"reviewHash\":\"" + HASH + "\"}"),
                PICKUP.replace("\"revisionNumber\":2", "\"revisionNumber\":2,\"revisionNumber\":3"))) {
            assertEquals(400, send(REVIEW, "POST", body, true).statusCode(), body);
        }
        assertEquals(
                400,
                send(APPROVAL, "POST", APPROVE.replace(HASH, "A".repeat(64)), true, "Idempotency-Key", KEY)
                        .statusCode());
        assertEquals(413, send(REVIEW, "POST", " ".repeat(16385), true).statusCode());
        var plain = HttpRequest.newBuilder(URI.create(base + REVIEW))
                .header("Content-Type", "text/plain")
                .header("Cookie", "casa_session=" + TOKEN)
                .header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN))
                .POST(HttpRequest.BodyPublishers.ofString(PICKUP))
                .build();
        assertEquals(
                415, client.send(plain, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(0, orders.calls);
    }

    @Test
    void enforcesCsrfOriginAndAdminRole() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + REVIEW))
                .header("Cookie", "casa_session=" + TOKEN)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(PICKUP))
                .build();
        assertEquals(
                403, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(
                403,
                send(REVIEW, "POST", PICKUP, true, "Origin", "http://foreign.invalid")
                        .statusCode());
        assertEquals(403, send("/api/admin/custom-orders", "GET", "", true).statusCode());
        assertEquals(403, send("/api/admin/custom-orders/31", "GET", "", true).statusCode());
        assertEquals(
                404,
                send("/api/admin/quotes/9/approval", "POST", APPROVE, true, "Idempotency-Key", KEY)
                        .statusCode());
        assertEquals(0, orders.calls);
        auth.role = "ADMIN";
        assertEquals(
                200,
                send("/api/admin/custom-orders?status=AWAITING_DEPOSIT&page=2", "GET", "", true)
                        .statusCode());
        assertNull(orders.scope);
        assertEquals("AWAITING_DEPOSIT", orders.status);
        assertEquals(2, orders.page);
        assertEquals(
                200, send("/api/admin/quotes/9/custom-order", "GET", "", true).statusCode());
        assertNull(orders.scope);
    }

    @Test
    void customerQueriesAreScopedToSession() throws Exception {
        assertEquals(200, send("/api/custom-orders", "GET", "", true).statusCode());
        assertEquals(7L, orders.scope);
        assertEquals(1, orders.page);
        assertEquals(200, send("/api/custom-orders/31", "GET", "", true).statusCode());
        assertEquals(7L, orders.scope);
        assertEquals(200, send("/api/quotes/9/custom-order", "GET", "", true).statusCode());
        assertEquals(7L, orders.scope);
        assertEquals(
                200, send("/api/custom-orders/by-key/" + KEY, "GET", "", true).statusCode());
        assertEquals(
                400,
                send("/api/custom-orders?status=AWAITING_DEPOSIT", "GET", "", true)
                        .statusCode());
        assertEquals(400, send("/api/custom-orders/0", "GET", "", true).statusCode());
        assertEquals(404, send("/api/custom-orders/31/extra", "GET", "", true).statusCode());
        assertEquals(404, send("/api/quotes/9/unknown", "GET", "", true).statusCode());
        assertEquals(405, send("/api/custom-orders/31", "POST", "", true).statusCode());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "page=0",
                "page=-1",
                "page=1.5",
                "page=2147483648",
                "page=1&page=2",
                "page=",
                "status=UNKNOWN",
                "status=",
                "page=1&",
                "other=1"
            })
    void rejectsInvalidAdminQueries(String query) throws Exception {
        auth.role = "ADMIN";
        assertEquals(
                400, send("/api/admin/custom-orders?" + query, "GET", "", true).statusCode());
        assertEquals(0, orders.calls);
    }

    @Test
    void preservesBusinessConflictsAndHidesSql() throws Exception {
        orders.conflict = true;
        assertEquals(409, send(REVIEW, "POST", PICKUP, true).statusCode());
        orders.conflict = false;
        orders.fail = true;
        var result = send(APPROVAL, "POST", APPROVE, true, "Idempotency-Key", KEY);
        assertEquals(500, result.statusCode());
        assertFalse(result.body().contains("SQL_SECRET"));
    }

    @Test
    void depositIsRoundedAndBalanceIsTheDifference() {
        var odd = CustomOrderRepository.split(new BigDecimal("73.21"), new BigDecimal("50.00"));
        assertEquals(new BigDecimal("36.61"), odd[0]);
        assertEquals(new BigDecimal("36.60"), odd[1]);
        var mirror = CustomOrderRepository.split(new BigDecimal("206.50"), new BigDecimal("50.00"));
        assertEquals(new BigDecimal("103.25"), mirror[0]);
        assertEquals(new BigDecimal("103.25"), mirror[1]);
        var delivery = CustomOrderRepository.split(new BigDecimal("98.20"), new BigDecimal("50.00"));
        assertEquals(new BigDecimal("49.10"), delivery[0]);
        assertEquals(new BigDecimal("49.10"), delivery[1]);
        var full = CustomOrderRepository.split(new BigDecimal("10.00"), new BigDecimal("100.00"));
        assertEquals(new BigDecimal("10.00"), full[0]);
        assertEquals(new BigDecimal("0.00"), full[1]);
        var tiny = CustomOrderRepository.split(new BigDecimal("0.01"), new BigDecimal("10.00"));
        assertEquals(new BigDecimal("0.01"), tiny[0]);
        assertEquals(new BigDecimal("0.00"), tiny[1]);
    }

    @Test
    void customerSimulatesInstallmentPaymentsWithKey() throws Exception {
        String body = "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\"}";
        assertEquals(
                400,
                send("/api/custom-orders/31/payments/simulate", "POST", body, true)
                        .statusCode());
        assertEquals(
                400,
                send(
                                "/api/custom-orders/31/payments/simulate",
                                "POST",
                                body.replace("PIX", "BOLETO"),
                                true,
                                "Idempotency-Key",
                                KEY)
                        .statusCode());
        assertEquals(
                400,
                send(
                                "/api/custom-orders/31/payments/simulate",
                                "POST",
                                body.replace("}", ",\"amount\":\"1\"}"),
                                true,
                                "Idempotency-Key",
                                KEY)
                        .statusCode());
        assertEquals(0, payments.calls);
        assertEquals(
                201,
                send("/api/custom-orders/31/payments/simulate", "POST", body, true, "Idempotency-Key", KEY)
                        .statusCode());
        assertEquals(7, payments.user);
        assertEquals(31, payments.order);
        assertEquals("PIX", payments.request.paymentMethod());
        assertEquals(UUID.fromString(KEY), payments.key);
        payments.replay = true;
        assertEquals(
                200,
                send("/api/custom-orders/31/payments/simulate", "POST", body, true, "Idempotency-Key", KEY)
                        .statusCode());
        assertEquals(
                200, send("/api/custom-orders/31/payments", "GET", "", true).statusCode());
        assertEquals(
                200,
                send("/api/custom-orders/31/payments/by-key/" + KEY, "GET", "", true)
                        .statusCode());
        assertEquals(
                405, send("/api/custom-orders/31/payments", "POST", body, true).statusCode());
        assertEquals(
                404,
                send("/api/custom-orders/31/transitions", "POST", "{}", true, "Idempotency-Key", KEY)
                        .statusCode());
        assertEquals(
                404,
                send("/api/admin/custom-orders/31/payments/simulate", "POST", body, true, "Idempotency-Key", KEY)
                        .statusCode());
    }

    @Test
    void adminTransitionsRequireRoleKeyAndStrictBody() throws Exception {
        String body =
                "{\"expectedStatus\":\"IN_PRODUCTION\",\"newStatus\":\"AWAITING_BALANCE\",\"reason\":\" Produção concluída. \"}";
        String path = "/api/admin/custom-orders/31/transitions";
        assertEquals(403, send(path, "POST", body, true, "Idempotency-Key", KEY).statusCode());
        auth.role = "ADMIN";
        assertEquals(400, send(path, "POST", body, true).statusCode());
        for (String invalid : List.of(
                body.replace("AWAITING_BALANCE", "IN_PRODUCTION"),
                body.replace("AWAITING_BALANCE", "SHIPPED"),
                body.replace("\" Produção concluída. \"", "\" \""),
                body.replace("}", ",\"performedBy\":\"1\"}")))
            assertEquals(
                    400,
                    send(path, "POST", invalid, true, "Idempotency-Key", KEY).statusCode(),
                    invalid);
        assertEquals(0, orders.calls);
        assertEquals(201, send(path, "POST", body, true, "Idempotency-Key", KEY).statusCode());
        assertEquals("Produção concluída.", orders.transition.reason());
        assertEquals(7, orders.user);
        orders.replay = true;
        assertEquals(200, send(path, "POST", body, true, "Idempotency-Key", KEY).statusCode());
        assertEquals(200, send(path + "/by-key/" + KEY, "GET", "", true).statusCode());
        assertEquals(405, send(path, "GET", "", true).statusCode());
        assertEquals(
                404,
                send(path + "/", "POST", body, true, "Idempotency-Key", KEY).statusCode());
    }

    @Test
    void readyDateCountsBusinessDaysAfterStart() {
        assertEquals(
                "2026-12-22",
                CustomOrderRepository.readyDate(java.time.OffsetDateTime.parse("2026-12-15T13:00:00Z"), 5)
                        .toString());
        assertEquals(
                "2026-12-21",
                CustomOrderRepository.readyDate(java.time.OffsetDateTime.parse("2026-12-19T13:00:00Z"), 1)
                        .toString());
        assertEquals(
                "2026-12-29",
                CustomOrderRepository.readyDate(java.time.OffsetDateTime.parse("2026-12-16T02:00:00Z"), 10)
                        .toString());
        assertEquals(
                List.of("AWAITING_BALANCE"),
                CustomOrderTransitions.allowed("IN_PRODUCTION", "PICKUP", new BigDecimal("10.00")));
        assertEquals(
                List.of("READY_FOR_DELIVERY"),
                CustomOrderTransitions.allowed("IN_PRODUCTION", "DELIVERY", new BigDecimal("0.00")));
        assertEquals(List.of(), CustomOrderTransitions.allowed("AWAITING_BALANCE", "PICKUP", new BigDecimal("10.00")));
        assertEquals(
                List.of(), CustomOrderTransitions.allowed("READY_FOR_PICKUP", "DELIVERY", new BigDecimal("10.00")));
    }

    @Test
    void mercadoPagoModeStartsAndSyncsInsteadOfSimulating() throws Exception {
        List<String> calls = new ArrayList<>();
        var checkout = new MercadoPagoCheckout(null, null, null, payments, orders, null, "http://127.0.0.1:5173") {
            @Override
            public String startCustom(long userId, long orderId) {
                calls.add("start " + userId + " " + orderId);
                return "https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=teste";
            }

            @Override
            public CustomOrder syncCustom(long userId, long orderId) {
                calls.add("sync " + userId + " " + orderId);
                return null;
            }
        };
        var guard = new SessionGuard(auth, new AuthSettings(base, false));
        server.removeContext("/api/custom-orders");
        server.createContext("/api/custom-orders", new CustomOrderHandler(orders, payments, guard, false, checkout));
        var started = send("/api/custom-orders/31/payments/checkout", "POST", "", true);
        assertEquals(201, started.statusCode());
        assertTrue(started.body().contains("\"checkoutUrl\":\"https://www.mercadopago.com.br/"));
        assertEquals(
                200,
                send("/api/custom-orders/31/payments/sync", "POST", "", true).statusCode());
        assertEquals(List.of("start 7 31", "sync 7 31"), calls);
        assertEquals(
                400,
                send("/api/custom-orders/31/payments/checkout", "POST", "{}", true)
                        .statusCode());
        assertEquals(
                405,
                send("/api/custom-orders/31/payments/sync", "GET", "", true).statusCode());
        assertEquals(
                401,
                send("/api/custom-orders/31/payments/checkout", "POST", "", false)
                        .statusCode());
        assertEquals(
                403,
                send("/api/custom-orders/31/payments/checkout", "POST", "", false, "Cookie", "casa_session=" + TOKEN)
                        .statusCode());
        assertEquals(
                404,
                send(
                                "/api/custom-orders/31/payments/simulate",
                                "POST",
                                "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\"}",
                                true,
                                "Idempotency-Key",
                                KEY)
                        .statusCode());
        assertEquals(2, calls.size());
        assertEquals(0, payments.calls);
        assertEquals(
                404,
                send("/api/admin/custom-orders/31/payments/checkout", "POST", "", true)
                        .statusCode());
    }

    @Test
    void customerCancelsWithCsrfAndNoBody() throws Exception {
        assertEquals(200, send("/api/custom-orders/31/cancel", "POST", "", true).statusCode());
        assertEquals(7L, orders.user);
        assertEquals(
                400, send("/api/custom-orders/31/cancel", "POST", "{}", true).statusCode());
        assertEquals(405, send("/api/custom-orders/31/cancel", "GET", "", true).statusCode());
        assertEquals(
                401, send("/api/custom-orders/31/cancel", "POST", "", false).statusCode());
        assertEquals(1, orders.calls);
    }

    static class Payments extends CustomOrderPaymentRepository {
        int calls;
        long user, order;
        UUID key;
        PaymentRequest request;
        boolean replay;

        Payments() {
            super(new br.com.casadasmolduras.payment.SimulatedPaymentGateway());
        }

        CustomOrderPayment payment() {
            return new CustomOrderPayment(
                    5,
                    31,
                    "DEPOSIT",
                    "PIX",
                    "APPROVED",
                    new BigDecimal("36.60"),
                    null,
                    "2026-12-15T12:00:00Z",
                    "SIMULATED");
        }

        @Override
        public Submission simulate(long userId, long orderId, UUID key, PaymentRequest request) {
            calls++;
            user = userId;
            order = orderId;
            this.key = key;
            this.request = request;
            return new Submission(payment(), null, replay);
        }

        @Override
        public List<CustomOrderPayment> list(long userId, long orderId) {
            calls++;
            return List.of(payment());
        }

        @Override
        public Submission findByKey(long userId, long orderId, UUID key) {
            calls++;
            return new Submission(payment(), null, true);
        }
    }

    static class Repository extends CustomOrderRepository {
        int calls, page;
        Long scope;
        long user, quote;
        String status, hash;
        UUID key;
        ApprovalRequest request;
        CustomOrderTransitionRequest transition;
        boolean replay, fail, conflict;

        Repository() {
            super(new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00")));
        }

        CustomOrder order() {
            return new CustomOrder(
                    31,
                    9,
                    2,
                    "AWAITING_DEPOSIT",
                    "FRAME",
                    "Spec",
                    "PICKUP",
                    "Bruno",
                    null,
                    null,
                    new BigDecimal("73.20"),
                    5,
                    new BigDecimal("0.00"),
                    new BigDecimal("73.20"),
                    new BigDecimal("50.00"),
                    new BigDecimal("36.60"),
                    new BigDecimal("36.60"),
                    "2026-12-15T12:00:00Z",
                    null,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    null,
                    List.of());
        }

        @Override
        public ApprovalReview review(long userId, long quoteId, ApprovalRequest request) {
            calls++;
            user = userId;
            quote = quoteId;
            this.request = request;
            if (conflict) throw new ApiException(409, "PROPOSAL_EXPIRED", "Validade encerrada.");
            return new ApprovalReview(
                    quoteId,
                    2,
                    request.fulfillmentMethod(),
                    request.recipientName(),
                    request.deliveryZone(),
                    request.deliveryAddress(),
                    new BigDecimal("73.20"),
                    5,
                    new BigDecimal("0.00"),
                    new BigDecimal("73.20"),
                    new BigDecimal("50.00"),
                    new BigDecimal("36.60"),
                    new BigDecimal("36.60"),
                    "2026-12-22T12:00:00Z",
                    HASH);
        }

        @Override
        public Approval approve(long userId, long quoteId, ApprovalRequest request, String reviewHash, UUID key)
                throws SQLException {
            calls++;
            user = userId;
            quote = quoteId;
            this.request = request;
            hash = reviewHash;
            this.key = key;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            return new Approval(order(), replay);
        }

        @Override
        public CustomOrder find(Long userId, long id) {
            calls++;
            scope = userId;
            return order();
        }

        @Override
        public CustomOrder cancel(long userId, long id) {
            calls++;
            user = userId;
            return order();
        }

        @Override
        public CustomOrder findByQuote(Long userId, long quoteId) {
            calls++;
            scope = userId;
            return order();
        }

        @Override
        public CustomOrder findByKey(long userId, UUID key) {
            calls++;
            scope = userId;
            return order();
        }

        @Override
        public Transition transition(long actorId, long orderId, UUID key, CustomOrderTransitionRequest request) {
            calls++;
            user = actorId;
            this.key = key;
            transition = request;
            return new Transition(order(), replay);
        }

        @Override
        public Transition findTransition(long actorId, long orderId, UUID key) {
            calls++;
            user = actorId;
            this.key = key;
            return new Transition(order(), true);
        }

        @Override
        public CustomOrderPage list(Long userId, String status, int page) {
            calls++;
            scope = userId;
            this.status = status;
            this.page = page;
            return new CustomOrderPage(List.of(order()), page, 20, false);
        }
    }
}
