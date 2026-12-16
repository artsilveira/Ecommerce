package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.payment.*;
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

class PaymentHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final String BODY = "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\"}";
    static final String PATH = "/api/orders/9/payments";
    static final AuthenticationService AUTH =
            new AuthenticationService(
                    new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC()) {
                @Override
                public RegisteredUser currentUser(String token) {
                    if (!TOKEN.equals(token)) throw new AuthenticationException();
                    return new RegisteredUser(7, "Cliente", "cliente@exemplo.test", "CUSTOMER");
                }
            };
    HttpServer server;
    HttpClient client;
    String base;
    Payments payments;

    @BeforeEach
    void setup() throws Exception {
        payments = new Payments();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/api/orders", new PaymentHandler(payments, new SessionGuard(AUTH, new AuthSettings(base, false))));
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, boolean auth, String... headers)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        if (auth)
            builder.header("Cookie", "casa_session=" + TOKEN).header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN));
        if (headers.length > 0) builder.headers(headers);
        return client.send(
                builder.method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> simulate(String body) throws Exception {
        return send(
                PATH + "/simulate",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
    }

    @Test
    void approvalUsesServerAmountAndAuthenticatedUser() throws Exception {
        var result = simulate(BODY);
        assertEquals(201, result.statusCode());
        assertEquals(7, payments.userId);
        assertEquals(9, payments.orderId);
        assertEquals("PIX", payments.request.paymentMethod());
        assertTrue(result.body().contains("69.90"));
        assertTrue(result.body().contains("CONFIRMED"));
        assertEquals("no-store", result.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(result.body().contains("request_hash"));
    }

    @Test
    void declineIsRecordedWithPendingOrderAndReplayIs200() throws Exception {
        var result = simulate(BODY.replace("APPROVED", "DECLINED"));
        assertEquals(201, result.statusCode());
        assertTrue(result.body().contains("SIMULATED_DECLINE"));
        assertTrue(result.body().contains("PENDING_PAYMENT"));
        payments.replay = true;
        assertEquals(200, simulate(BODY).statusCode());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "null",
                "{\"paymentMethod\":\"PIX\"}",
                "{\"paymentMethod\":\"BOLETO\",\"outcome\":\"APPROVED\"}",
                "{\"paymentMethod\":\"PIX\",\"outcome\":\"approved\"}",
                "{\"paymentMethod\":\"PIX\",\"outcome\":null}",
                "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\",\"amount\":0.01}",
                "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\",\"userId\":8}",
                "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\",\"cardNumber\":\"123\"}",
                "{\"paymentMethod\":\"PIX\",\"paymentMethod\":\"CARD\",\"outcome\":\"APPROVED\"}",
                "{\"paymentMethod\":\"PIX\",\"outcome\":\"APPROVED\"} {}"
            })
    void rejectsUntrustedPaymentBodies(String body) throws Exception {
        assertEquals(400, simulate(body).statusCode());
        assertNull(payments.request);
    }

    @Test
    void validatesKeysLimitsAndMethods() throws Exception {
        assertEquals(400, send(PATH + "/simulate", "POST", BODY, true).statusCode());
        assertEquals(
                400,
                send(PATH + "/simulate", "POST", BODY, true, "Idempotency-Key", "1-1-1-1-1")
                        .statusCode());
        assertEquals(413, simulate(" ".repeat(8193)).statusCode());
        assertEquals(405, send(PATH + "/simulate", "GET", "", true).statusCode());
        assertEquals(405, send(PATH, "POST", BODY, true).statusCode());
        assertEquals(400, send("/api/orders/abc/payments", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "?userId=8", "GET", "", true).statusCode());
        assertEquals(404, send(PATH + "/extra", "GET", "", true).statusCode());
    }

    @Test
    void historyAndRecoveryAreAuthenticatedAndScopedByUser() throws Exception {
        assertEquals(200, send(PATH, "GET", "", true).statusCode());
        assertEquals(7, payments.userId);
        assertEquals(
                200,
                send(PATH + "/by-key/" + UUID.randomUUID(), "GET", "", true).statusCode());
        assertEquals(401, send(PATH, "GET", "", false).statusCode());
        assertEquals(
                401,
                send(
                                PATH + "/simulate",
                                "POST",
                                BODY,
                                false,
                                "Idempotency-Key",
                                UUID.randomUUID().toString())
                        .statusCode());
        var request = HttpRequest.newBuilder(URI.create(base + PATH + "/simulate"))
                .header("Content-Type", "application/json")
                .header("Cookie", "casa_session=" + TOKEN)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(BODY))
                .build();
        assertEquals(
                403, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(
                403,
                send(PATH, "GET", "", true, "Origin", "http://foreign.invalid").statusCode());
    }

    @Test
    void preservesDomainConflictsAndHidesInfrastructureErrors() throws Exception {
        payments.conflict = true;
        var conflict = simulate(BODY);
        assertEquals(409, conflict.statusCode());
        assertTrue(conflict.body().contains("ORDER_EXPIRED"));
        payments.conflict = false;
        payments.fail = true;
        var failure = simulate(BODY);
        assertEquals(500, failure.statusCode());
        assertFalse(failure.body().contains("SQL_SECRET"));
    }

    @Test
    void gatewayAndHashDoNotAcceptArbitraryAmountsOrStatuses() {
        var gateway = new SimulatedPaymentGateway();
        assertEquals(
                new PaymentGateway.Decision("APPROVED", null),
                gateway.simulate(new PaymentRequest("CARD", "APPROVED"), new BigDecimal("69.90")));
        assertEquals(
                "SIMULATED_DECLINE",
                gateway.simulate(new PaymentRequest("PIX", "DECLINED"), new BigDecimal("69.90"))
                        .failureCode());
        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.simulate(new PaymentRequest("PIX", "APPROVED"), BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new PaymentGateway.Decision("APPROVED", "WRONG"));
        assertThrows(IllegalArgumentException.class, () -> new PaymentGateway.Decision("DECLINED", null));
        var request = new PaymentRequest("PIX", "APPROVED");
        var hash = PaymentHashes.submission(7, 9, request);
        assertNotEquals(hash, PaymentHashes.submission(8, 9, request));
        assertNotEquals(hash, PaymentHashes.submission(7, 10, request));
        assertNotEquals(hash, PaymentHashes.submission(7, 9, new PaymentRequest("CARD", "APPROVED")));
    }

    static class Payments extends PaymentRepository {
        long userId, orderId;
        PaymentRequest request;
        boolean replay, fail, conflict;

        Payments() {
            super(
                    new OrderRepository(new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"))),
                    new SimulatedPaymentGateway());
        }

        Submission result(String status) {
            var payment = new PaymentAttempt(
                    3,
                    9,
                    "PIX",
                    status,
                    new BigDecimal("69.90"),
                    status.equals("DECLINED") ? "SIMULATED_DECLINE" : null,
                    "2026-12-14T12:00:00Z",
                    "SIMULATED");
            var order = new OrderDetail(
                    9,
                    status.equals("APPROVED") ? "CONFIRMED" : "PENDING_PAYMENT",
                    "PICKUP",
                    "Cliente",
                    null,
                    null,
                    new BigDecimal("69.90"),
                    BigDecimal.ZERO,
                    new BigDecimal("69.90"),
                    "2026-12-14T12:00:00Z",
                    "2026-12-14T12:30:00Z",
                    List.of());
            return new Submission(payment, order, replay);
        }

        @Override
        public Submission simulate(long user, long order, UUID key, PaymentRequest request) throws SQLException {
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            if (conflict) throw new ApiException(409, "ORDER_EXPIRED", "A reserva expirou.");
            this.userId = user;
            this.orderId = order;
            this.request = request;
            return result(request.outcome());
        }

        @Override
        public List<PaymentAttempt> list(long user, long order) {
            userId = user;
            orderId = order;
            return List.of();
        }

        @Override
        public Submission findByKey(long user, long order, UUID key) {
            userId = user;
            orderId = order;
            return result("APPROVED");
        }
    }
}
