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
import java.net.*;
import java.net.http.*;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InventoryHandlerTest {
    static final String TOKEN = SessionTokens.create(), PATH = "/api/admin/inventory";
    static final String BODY = "{\"stockDelta\":-2,\"reason\":\" Conferência física. \"}";

    static class Auth extends AuthenticationService {
        String role = "ADMIN";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Operador", "operador@exemplo.test", role);
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Stock inventory;
    Auth auth;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        inventory = new Stock();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                PATH, new InventoryHandler(inventory, new SessionGuard(auth, new AuthSettings(base, false))));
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

    HttpResponse<String> adjust(String body) throws Exception {
        return send(
                PATH + "/9/adjustments",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
    }

    @Test
    void authorizesAllRoutesBeforeAccessingInventory() throws Exception {
        for (String path : List.of(PATH, PATH + "/9", PATH + "/9/adjustments/by-key/" + UUID.randomUUID()))
            assertEquals(401, send(path, "GET", "", false).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(403, send(PATH, "GET", "", true).statusCode());
        assertEquals(403, send(PATH + "/9", "GET", "", true).statusCode());
        assertEquals(403, adjust(BODY).statusCode());
        assertEquals(0, inventory.calls);
    }

    @Test
    void rechecksRoleWithExistingSession() throws Exception {
        assertEquals(200, send(PATH, "GET", "", true).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(403, send(PATH, "GET", "", true).statusCode());
        assertEquals(1, inventory.calls);
    }

    @Test
    void combinedFiltersAndPaginationAreNormalized() throws Exception {
        var response = send(PATH + "?q=%20SKU%20&lowStock=true&page=2", "GET", "", true);
        assertEquals(200, response.statusCode());
        assertEquals(new InventoryFilter(2, "SKU", true), inventory.filter);
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(200, send(PATH, "GET", "", true).statusCode());
        assertEquals(new InventoryFilter(1, null, false), inventory.filter);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "page=0",
                "page=-1",
                "page=1.0",
                "page=2147483648",
                "page=1&page=2",
                "page=1&%70age=2",
                "lowStock=1",
                "lowStock=TRUE",
                "lowStock=",
                "q=",
                "q=%20",
                "q=%0a",
                "unknown=1",
                "q=a&"
            })
    void rejectsUnknownRepeatedAndInvalidFilters(String query) throws Exception {
        assertEquals(400, send(PATH + "?" + query, "GET", "", true).statusCode());
        assertEquals(0, inventory.calls);
    }

    @Test
    void bindsActorAndSignedDeltaAndReturnsReplay() throws Exception {
        assertEquals(201, adjust(BODY).statusCode());
        assertEquals(7, inventory.actor);
        assertEquals(9, inventory.id);
        assertEquals(new StockAdjustmentRequest(-2, "Conferência física."), inventory.request);
        inventory.replay = true;
        assertEquals(200, adjust(BODY).statusCode());
        assertEquals(
                200,
                send(PATH + "/9/adjustments/by-key/" + UUID.randomUUID(), "GET", "", true)
                        .statusCode());
        assertEquals(7, inventory.actor);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "null",
                "{\"stockDelta\":0,\"reason\":\"A\"}",
                "{\"stockDelta\":1000001,\"reason\":\"A\"}",
                "{\"stockDelta\":-1000001,\"reason\":\"A\"}",
                "{\"stockDelta\":1.0,\"reason\":\"A\"}",
                "{\"stockDelta\":1e2,\"reason\":\"A\"}",
                "{\"stockDelta\":\"1\",\"reason\":\"A\"}",
                "{\"stockDelta\":1,\"reason\":null}",
                "{\"stockDelta\":1,\"reason\":\" \"}",
                "{\"stockDelta\":1,\"reason\":\"A\",\"stockDelta\":2}",
                "{\"stockDelta\":1,\"reason\":\"A\",\"performedBy\":1}",
                "{\"stockDelta\":1,\"reason\":\"A\",\"reservedDelta\":0}",
                "{\"stockDelta\":1,\"reason\":\"A\"}{}",
                "{\"stockDelta\":1,\"reason\":\"a\\nb\"}"
            })
    void rejectsMalformedOrUnauthorizedBodies(String body) throws Exception {
        assertEquals(400, adjust(body).statusCode());
        assertEquals(0, inventory.calls);
    }

    @Test
    void enforcesOriginCsrfKeyAndBodyLimits() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + PATH + "/9/adjustments"))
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
        assertEquals(400, send(PATH + "/9/adjustments", "POST", BODY, true).statusCode());
        assertEquals(
                400,
                send(PATH + "/9/adjustments", "POST", BODY, true, "Idempotency-Key", "1-1-1-1-1")
                        .statusCode());
        assertEquals(413, adjust(" ".repeat(8193)).statusCode());
        var wrongType = HttpRequest.newBuilder(URI.create(base + PATH + "/9/adjustments"))
                .header("Cookie", "casa_session=" + TOKEN)
                .header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN))
                .header("Content-Type", "text/plain")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(BODY))
                .build();
        assertEquals(
                415,
                client.send(wrongType, HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @Test
    void rejectsBadPathsAndMethodsAndPreservesBusinessErrors() throws Exception {
        assertEquals(405, send(PATH, "POST", BODY, true).statusCode());
        assertEquals(405, send(PATH + "/9/adjustments", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/0", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/9223372036854775808", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/9?q=a", "GET", "", true).statusCode());
        assertEquals(404, send(PATH + "/9/extra", "GET", "", true).statusCode());
        inventory.conflict = true;
        assertEquals(409, adjust(BODY).statusCode());
        inventory.conflict = false;
        inventory.fail = true;
        var response = adjust(BODY);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("SQL_SECRET"));
    }

    @Test
    void modelRejectsOverflowAndInvalidUnicode() {
        assertThrows(IllegalArgumentException.class, () -> new StockAdjustmentRequest(Integer.MIN_VALUE, "A"));
        assertThrows(IllegalArgumentException.class, () -> new StockAdjustmentRequest(1, "x".repeat(501)));
        assertThrows(IllegalArgumentException.class, () -> new StockAdjustmentRequest(1, "\uD800"));
        assertEquals(-1000000, new StockAdjustmentRequest(-1000000, "A").stockDelta());
        assertEquals(1000000, new StockAdjustmentRequest(1000000, "A").stockDelta());
    }

    static class Stock extends InventoryRepository {
        int calls;
        long actor, id;
        InventoryFilter filter;
        StockAdjustmentRequest request;
        boolean replay, conflict, fail;

        InventoryDetail detail() {
            return new InventoryDetail(
                    new InventoryItem(
                            9,
                            1,
                            "Moldura",
                            "SKU",
                            "Preto",
                            new java.math.BigDecimal("89.90"),
                            true,
                            true,
                            true,
                            12,
                            3,
                            9,
                            false),
                    List.of(),
                    false);
        }

        @Override
        public InventoryPage list(InventoryFilter filter) {
            calls++;
            this.filter = filter;
            return new InventoryPage(List.of(), filter.page(), 20, false);
        }

        @Override
        public InventoryDetail find(long id) {
            calls++;
            return detail();
        }

        @Override
        public Adjustment adjust(long actor, long id, UUID key, StockAdjustmentRequest request) throws SQLException {
            calls++;
            this.actor = actor;
            this.id = id;
            this.request = request;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            if (conflict) throw new CheckoutException(409, "STOCK_RESERVED", "Unidades reservadas.");
            return new Adjustment(detail(), replay);
        }

        @Override
        public Adjustment findByKey(long actor, long id, UUID key) {
            calls++;
            this.actor = actor;
            return new Adjustment(detail(), true);
        }
    }
}
