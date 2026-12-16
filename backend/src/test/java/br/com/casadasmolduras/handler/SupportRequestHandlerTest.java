package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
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

class SupportRequestHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final String SUBMISSION =
            "{\"orderId\":9,\"customOrderId\":null,\"requestType\":\"DAMAGE\",\"description\":\" Vidro trincado na entrega.\\r\\nFoto enviada. \"}";
    static final String DECISION =
            "{\"expectedStatus\":\"UNDER_REVIEW\",\"decision\":\"RESOLVED\",\"resolution\":\"Reembolso integral.\",\"refund\":true,\"restock\":false}";

    static class Auth extends AuthenticationService {
        String role = "CUSTOMER";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(3, "Carla", "carla@exemplo.test", role);
        }
    }

    static class Requests extends SupportRequestRepository {
        int calls;
        Long user;
        Long actor;
        SupportRequestSubmission submission;
        SupportDecision decision;
        String status;
        int page;
        UUID key;
        boolean fail;

        SupportRequest request() {
            return new SupportRequest(
                    5,
                    9L,
                    null,
                    "DAMAGE",
                    "Vidro trincado.",
                    "OPEN",
                    null,
                    null,
                    null,
                    "2026-12-15T12:00:00Z",
                    new SupportRequest.Target(
                            "COMPLETED",
                            "PICKUP",
                            new BigDecimal("89.90"),
                            new BigDecimal("89.90"),
                            new BigDecimal("0.00")),
                    null,
                    List.of());
        }

        @Override
        public Result create(long userId, UUID key, SupportRequestSubmission submission) throws SQLException {
            calls++;
            user = userId;
            this.key = key;
            this.submission = submission;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            return new Result(request(), false);
        }

        @Override
        public SupportRequest find(Long userId, long id) {
            calls++;
            user = userId;
            return request();
        }

        @Override
        public SupportRequest findByKey(long userId, UUID key) {
            calls++;
            user = userId;
            this.key = key;
            return request();
        }

        @Override
        public SupportRequestPage list(Long userId, String status, int page) {
            calls++;
            user = userId;
            this.status = status;
            this.page = page;
            return new SupportRequestPage(List.of(request()), page, 20, false);
        }

        @Override
        public Result review(long actorId, long id) {
            calls++;
            actor = actorId;
            return new Result(request(), false);
        }

        @Override
        public Result decide(long actorId, long id, UUID key, SupportDecision decision) {
            calls++;
            actor = actorId;
            this.key = key;
            this.decision = decision;
            return new Result(request(), false);
        }

        @Override
        public Result findDecision(long actorId, long id, UUID key) {
            calls++;
            actor = actorId;
            return new Result(request(), true);
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Requests requests;
    Auth auth;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        requests = new Requests();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var guard = new SessionGuard(auth, new AuthSettings(base, false));
        server.createContext("/api/support-requests", new SupportRequestHandler(requests, guard, false));
        server.createContext("/api/admin/support-requests", new SupportRequestHandler(requests, guard, true));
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

    HttpResponse<String> create(String body) throws Exception {
        return send(
                "/api/support-requests",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
    }

    HttpResponse<String> decide(String body) throws Exception {
        return send(
                "/api/admin/support-requests/5/decision",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
    }

    @Test
    void customerOpensRequestWithKeyAndNormalizedDescription() throws Exception {
        var response = create(SUBMISSION);
        assertEquals(201, response.statusCode());
        assertEquals(3L, requests.user);
        assertEquals(9L, requests.submission.orderId());
        assertEquals("Vidro trincado na entrega.\nFoto enviada.", requests.submission.description());
        assertEquals(
                "/api/support-requests/5",
                response.headers().firstValue("Location").orElseThrow());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(
                400, send("/api/support-requests", "POST", SUBMISSION, true).statusCode());
        assertEquals(
                403,
                client.send(
                                HttpRequest.newBuilder(URI.create(base + "/api/support-requests"))
                                        .header("Content-Type", "application/json")
                                        .header("Cookie", "casa_session=" + TOKEN)
                                        .header(
                                                "Idempotency-Key",
                                                UUID.randomUUID().toString())
                                        .POST(HttpRequest.BodyPublishers.ofString(SUBMISSION))
                                        .build(),
                                HttpResponse.BodyHandlers.ofString())
                        .statusCode());
        assertEquals(401, send("/api/support-requests", "GET", "", false).statusCode());
        assertEquals(1, requests.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"requestType\":\"DAMAGE\",\"description\":\"Sem destino.\"}",
                "{\"orderId\":9,\"customOrderId\":4,\"requestType\":\"DAMAGE\",\"description\":\"Dois destinos.\"}",
                "{\"orderId\":\"9\",\"requestType\":\"DAMAGE\",\"description\":\"Texto.\"}",
                "{\"orderId\":0,\"requestType\":\"DAMAGE\",\"description\":\"Texto.\"}",
                "{\"orderId\":9.5,\"requestType\":\"DAMAGE\",\"description\":\"Texto.\"}",
                "{\"orderId\":9,\"requestType\":\"REFUND\",\"description\":\"Texto.\"}",
                "{\"orderId\":9,\"requestType\":\"DAMAGE\",\"description\":\"   \"}",
                "{\"orderId\":9,\"requestType\":\"DAMAGE\",\"description\":\"Texto.\",\"userId\":4}",
                "{\"orderId\":9,\"orderId\":9,\"requestType\":\"DAMAGE\",\"description\":\"Texto.\"}",
                "{\"orderId\":9,\"requestType\":\"DAMAGE\"}"
            })
    void invalidSubmissionsNeverReachRepository(String body) throws Exception {
        var response = create(body);
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("INVALID_SUPPORT_REQUEST"));
        assertEquals(0, requests.calls);
    }

    @Test
    void longDescriptionIsRejected() throws Exception {
        assertEquals(
                400,
                create("{\"orderId\":9,\"requestType\":\"OTHER\",\"description\":\"" + "a".repeat(2001) + "\"}")
                        .statusCode());
        assertEquals(
                201,
                create("{\"customOrderId\":4,\"requestType\":\"OTHER\",\"description\":\"" + "a".repeat(2000) + "\"}")
                        .statusCode());
        assertEquals(4L, requests.submission.customOrderId());
    }

    @Test
    void customerReadsOnlyOwnScopeAndCannotUseAdminRoutes() throws Exception {
        assertEquals(200, send("/api/support-requests?page=2", "GET", "", true).statusCode());
        assertEquals(3L, requests.user);
        assertEquals(2, requests.page);
        assertEquals(
                400, send("/api/support-requests?status=OPEN", "GET", "", true).statusCode());
        assertEquals(200, send("/api/support-requests/5", "GET", "", true).statusCode());
        assertEquals(3L, requests.user);
        assertEquals(
                200,
                send("/api/support-requests/by-key/" + UUID.randomUUID(), "GET", "", true)
                        .statusCode());
        assertEquals(
                404,
                send("/api/support-requests/5/decision", "POST", DECISION, true).statusCode());
        assertEquals(403, send("/api/admin/support-requests", "GET", "", true).statusCode());
        assertEquals(403, decide(DECISION).statusCode());
        assertEquals(400, send("/api/support-requests/abc", "GET", "", true).statusCode());
        assertEquals(405, send("/api/support-requests/5", "DELETE", "", true).statusCode());
    }

    @Test
    void adminListsReviewsAndDecidesWithStrictBody() throws Exception {
        auth.role = "ADMIN";
        assertEquals(
                200,
                send("/api/admin/support-requests?status=UNDER_REVIEW&page=1", "GET", "", true)
                        .statusCode());
        assertNull(requests.user);
        assertEquals("UNDER_REVIEW", requests.status);
        assertEquals(
                400,
                send("/api/admin/support-requests?status=DONE", "GET", "", true).statusCode());
        assertEquals(
                200,
                send("/api/admin/support-requests/5/review", "POST", "", true).statusCode());
        assertEquals(3L, requests.actor);
        assertEquals(
                400,
                send("/api/admin/support-requests/5/review", "POST", "{}", true).statusCode());
        var decided = decide(DECISION);
        assertEquals(201, decided.statusCode());
        assertTrue(requests.decision.refund());
        assertFalse(requests.decision.restock());
        assertEquals(
                400,
                send("/api/admin/support-requests/5/decision", "POST", DECISION, true)
                        .statusCode());
        for (String body : List.of(
                "{\"expectedStatus\":\"UNDER_REVIEW\",\"decision\":\"REJECTED\",\"resolution\":\"Recusado.\",\"refund\":true,\"restock\":false}",
                "{\"expectedStatus\":\"UNDER_REVIEW\",\"decision\":\"RESOLVED\",\"resolution\":\"Resolvido.\",\"refund\":false,\"restock\":true}",
                "{\"expectedStatus\":\"RESOLVED\",\"decision\":\"RESOLVED\",\"resolution\":\"Resolvido.\",\"refund\":false,\"restock\":false}",
                "{\"expectedStatus\":\"OPEN\",\"decision\":\"RESOLVED\",\"resolution\":\"Resolvido.\",\"refund\":\"true\",\"restock\":false}",
                "{\"expectedStatus\":\"OPEN\",\"decision\":\"RESOLVED\",\"resolution\":\"Resolvido.\",\"refund\":false}",
                "{\"expectedStatus\":\"OPEN\",\"decision\":\"RESOLVED\",\"resolution\":\"\",\"refund\":false,\"restock\":false}"))
            assertEquals(400, decide(body).statusCode(), body);
        assertEquals(
                200,
                send("/api/admin/support-requests/5/decision/by-key/" + UUID.randomUUID(), "GET", "", true)
                        .statusCode());
        assertEquals(4, requests.calls);
    }

    @Test
    void sqlDetailsStayHidden() throws Exception {
        requests.fail = true;
        var response = create(SUBMISSION);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("SQL_SECRET"));
    }
}
