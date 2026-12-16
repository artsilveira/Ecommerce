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

class AdminOrderHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final String BODY =
            "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"PREPARING\",\"reason\":\" Preparação iniciada. \"}";
    static final String PATH = "/api/admin/orders";
    static final CheckoutSettings SETTINGS = new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"));

    static class Auth extends AuthenticationService {
        String role = "ADMIN";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Operador", "admin@exemplo.test", role);
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Orders orders;
    Auth auth;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        orders = new Orders();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                PATH, new AdminOrderHandler(orders, new SessionGuard(auth, new AuthSettings(base, false))));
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

    HttpResponse<String> transition(String body) throws Exception {
        return send(
                PATH + "/9/transitions",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
    }

    @Test
    void customerAndAnonymousCannotReadOrChangeAnyOrder() throws Exception {
        assertEquals(401, send(PATH, "GET", "", false).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(403, send(PATH, "GET", "", true).statusCode());
        assertEquals(403, send(PATH + "/9", "GET", "", true).statusCode());
        assertEquals(403, transition(BODY).statusCode());
        assertEquals(
                403,
                send(PATH + "/9/transitions/by-key/" + UUID.randomUUID(), "GET", "", true)
                        .statusCode());
        assertEquals(0, orders.calls);
    }

    @Test
    void roleIsRecheckedWithSameSessionOnEveryRequest() throws Exception {
        assertEquals(200, send(PATH, "GET", "", true).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(403, send(PATH, "GET", "", true).statusCode());
        assertEquals(1, orders.calls);
    }

    @Test
    void listParsesCombinedFiltersAndPagination() throws Exception {
        var response = send(PATH + "?status=CONFIRMED&fulfillmentMethod=DELIVERY&page=2", "GET", "", true);
        assertEquals(200, response.statusCode());
        assertEquals(new AdminOrderFilter(2, "CONFIRMED", "DELIVERY"), orders.filter);
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(response.body().contains("hasNext"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "page=0",
                "page=-1",
                "page=1.0",
                "page=2147483648",
                "page=",
                "page=1&page=2",
                "page=1&%70age=2",
                "unknown=1",
                "status=PAID",
                "status=",
                "fulfillmentMethod=OUTSIDE",
                "status=CONFIRMED&"
            })
    void rejectsInvalidOrRepeatedFilters(String query) throws Exception {
        assertEquals(400, send(PATH + "?" + query, "GET", "", true).statusCode());
        assertEquals(0, orders.calls);
    }

    @Test
    void transitionBindsActorNormalizesReasonAndReturnsReplayCode() throws Exception {
        var response = transition(BODY);
        assertEquals(201, response.statusCode());
        assertEquals(7, orders.actor);
        assertEquals(9, orders.orderId);
        assertEquals("Preparação iniciada.", orders.request.reason());
        orders.replay = true;
        assertEquals(200, transition(BODY).statusCode());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "null",
                "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"PREPARING\"}",
                "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"CONFIRMED\",\"reason\":\"Motivo\"}",
                "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"PREPARING\",\"reason\":\" \"}",
                "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"PREPARING\",\"reason\":null}",
                "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"PREPARING\",\"reason\":\"Motivo\",\"performedBy\":8}",
                "{\"expectedStatus\":\"CONFIRMED\",\"newStatus\":\"PREPARING\",\"reason\":\"Um\",\"reason\":\"Outro\"}"
            })
    void rejectsInvalidTransitionBodies(String body) throws Exception {
        assertEquals(400, transition(body).statusCode());
        assertEquals(0, orders.calls);
    }

    @Test
    void requiresCsrfOriginAndCanonicalKey() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + PATH + "/9/transitions"))
                .header("Cookie", "casa_session=" + TOKEN)
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(BODY))
                .build();
        assertEquals(
                403, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(
                403,
                send(PATH, "GET", "", true, "Origin", "http://foreign.invalid").statusCode());
        assertEquals(400, send(PATH + "/9/transitions", "POST", BODY, true).statusCode());
        assertEquals(
                400,
                send(PATH + "/9/transitions", "POST", BODY, true, "Idempotency-Key", "1-1-1-1-1")
                        .statusCode());
        assertEquals(413, transition(" ".repeat(8193)).statusCode());
    }

    @Test
    void enforcesMethodsPathsAndRecoveryActor() throws Exception {
        assertEquals(405, send(PATH, "POST", BODY, true).statusCode());
        assertEquals(405, send(PATH + "/9/transitions", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/0", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/abc", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/9?page=1", "GET", "", true).statusCode());
        assertEquals(404, send(PATH + "/9/extra", "GET", "", true).statusCode());
        assertEquals(
                200,
                send(PATH + "/9/transitions/by-key/" + UUID.randomUUID(), "GET", "", true)
                        .statusCode());
        assertEquals(7, orders.actor);
    }

    @Test
    void hidesDatabaseDetailsAndPreservesStatusConflict() throws Exception {
        orders.fail = true;
        var response = transition(BODY);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("SQL_SECRET"));
        orders.fail = false;
        orders.conflict = true;
        assertEquals(409, transition(BODY).statusCode());
    }

    @Test
    void onlyDocumentedBusinessTransitionsAreAllowed() {
        Set<String> pickup = Set.of("CONFIRMED>PREPARING", "PREPARING>READY_FOR_PICKUP", "READY_FOR_PICKUP>COMPLETED");
        Set<String> delivery = Set.of(
                "CONFIRMED>PREPARING",
                "PREPARING>READY_FOR_DELIVERY",
                "READY_FOR_DELIVERY>OUT_FOR_DELIVERY",
                "OUT_FOR_DELIVERY>COMPLETED");
        for (String method : List.of("PICKUP", "DELIVERY"))
            for (String from : OrderTransitions.STATUSES)
                for (String to : OrderTransitions.STATUSES) {
                    assertEquals(
                            (method.equals("PICKUP") ? pickup : delivery).contains(from + ">" + to),
                            OrderTransitions.allowed(from, method).contains(to),
                            method + ":" + from + ">" + to);
                }
        assertThrows(
                IllegalArgumentException.class,
                () -> new OrderTransitionRequest("CONFIRMED", "PREPARING", "x".repeat(501)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new OrderTransitionRequest("CONFIRMED", "PREPARING", "Uma\nlinha"));
    }

    @Test
    void cancellationRequiresKeyAndStrictBody() throws Exception {
        var response = send(
                PATH + "/9/cancellation",
                "POST",
                "{\"expectedStatus\":\"CONFIRMED\",\"reason\":\" Cliente desistiu. \"}",
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
        assertEquals(201, response.statusCode());
        assertEquals("Cliente desistiu.", orders.cancellation.reason());
        assertEquals(9L, orders.orderId);
        assertEquals(
                400,
                send(
                                PATH + "/9/cancellation",
                                "POST",
                                "{\"expectedStatus\":\"CONFIRMED\",\"reason\":\"Motivo.\"}",
                                true)
                        .statusCode());
        for (String body : List.of(
                "{\"expectedStatus\":\"CONFIRMED\"}",
                "{\"expectedStatus\":\"PAID\",\"reason\":\"Motivo.\"}",
                "{\"expectedStatus\":\"CONFIRMED\",\"reason\":\"Motivo.\",\"refund\":\"0\"}"))
            assertEquals(
                    400,
                    send(
                                    PATH + "/9/cancellation",
                                    "POST",
                                    body,
                                    true,
                                    "Idempotency-Key",
                                    UUID.randomUUID().toString())
                            .statusCode(),
                    body);
        auth.role = "CUSTOMER";
        assertEquals(
                403,
                send(
                                PATH + "/9/cancellation",
                                "POST",
                                "{\"expectedStatus\":\"CONFIRMED\",\"reason\":\"Motivo.\"}",
                                true,
                                "Idempotency-Key",
                                UUID.randomUUID().toString())
                        .statusCode());
        assertEquals(1, orders.calls);
    }

    static class Orders extends AdminOrderRepository {
        int calls;
        long actor, orderId;
        AdminOrderFilter filter;
        OrderTransitionRequest request;
        boolean replay, fail, conflict;

        Orders() {
            super(new OrderRepository(SETTINGS));
        }

        AdminOrderDetail detail() {
            return new AdminOrderDetail(
                    new OrderDetail(
                            9,
                            "PREPARING",
                            "PICKUP",
                            "Cliente",
                            null,
                            null,
                            new BigDecimal("69.90"),
                            BigDecimal.ZERO,
                            new BigDecimal("69.90"),
                            "2026-12-14T12:00:00Z",
                            "2026-12-14T12:30:00Z",
                            List.of()),
                    new AdminOrderDetail.Customer(1, "Cliente", "cliente@exemplo.test"),
                    List.of(),
                    List.of("READY_FOR_PICKUP"));
        }

        @Override
        public AdminOrderPage list(AdminOrderFilter filter) {
            calls++;
            this.filter = filter;
            return new AdminOrderPage(List.of(), filter.page(), 20, false);
        }

        @Override
        public AdminOrderDetail find(long id) {
            calls++;
            orderId = id;
            return detail();
        }

        @Override
        public Transition transition(long actor, long orderId, UUID key, OrderTransitionRequest request)
                throws SQLException {
            calls++;
            this.actor = actor;
            this.orderId = orderId;
            this.request = request;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            if (conflict) throw new CheckoutException(409, "ORDER_STATUS_CHANGED", "Pedido atualizado.");
            return new Transition(detail(), replay);
        }

        OrderCancellationRequest cancellation;

        @Override
        public Transition cancel(long actor, long orderId, UUID key, OrderCancellationRequest request) {
            calls++;
            this.actor = actor;
            this.orderId = orderId;
            this.cancellation = request;
            return new Transition(detail(), false);
        }

        @Override
        public Transition findByKey(long actor, long orderId, UUID key) {
            calls++;
            this.actor = actor;
            this.orderId = orderId;
            return new Transition(detail(), true);
        }
    }
}
