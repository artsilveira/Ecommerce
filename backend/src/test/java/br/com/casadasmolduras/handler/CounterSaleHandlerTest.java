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

class CounterSaleHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final String BODY =
            "{\"items\":[{\"variantId\":9,\"quantity\":2},{\"variantId\":4,\"quantity\":1}],\"paymentMethod\":\"PIX\",\"customerName\":\" Joana \",\"notes\":null,\"expectedTotal\":214.8}";

    static class Auth extends AuthenticationService {
        String role = "ADMIN";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Loja", "loja@exemplo.test", role);
        }
    }

    static class Sales extends CounterSaleRepository {
        int calls, page;
        long actor;
        UUID key;
        CounterSaleRequest request;
        boolean fail;

        CounterSale sale() {
            return new CounterSale(
                    3, 7, "Loja", "Joana", "PIX", new BigDecimal("214.80"), null, "2026-12-16T12:00:00Z", List.of());
        }

        @Override
        public Result create(long actorId, UUID key, CounterSaleRequest request) throws SQLException {
            calls++;
            actor = actorId;
            this.key = key;
            this.request = request;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            return new Result(sale(), false);
        }

        @Override
        public CounterSale find(long id) {
            calls++;
            return sale();
        }

        @Override
        public Result findByKey(long actorId, UUID key) {
            calls++;
            actor = actorId;
            this.key = key;
            return new Result(sale(), true);
        }

        @Override
        public CounterSale.Page list(int page) {
            calls++;
            this.page = page;
            return new CounterSale.Page(List.of(), page, 20, false);
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Sales sales;
    Auth auth;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        sales = new Sales();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/api/admin/counter-sales",
                new CounterSaleHandler(sales, new SessionGuard(auth, new AuthSettings(base, false))));
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, boolean csrf, String... headers)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + "/api/admin/counter-sales" + path))
                .header("Content-Type", "application/json")
                .header("Cookie", "casa_session=" + TOKEN);
        if (csrf) builder.header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN));
        if (headers.length > 0) builder.headers(headers);
        return client.send(
                builder.method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> create(String body) throws Exception {
        return send("", "POST", body, true, "Idempotency-Key", UUID.randomUUID().toString());
    }

    @Test
    void adminRegistersSaleWithKeyAndCanonicalItems() throws Exception {
        String key = UUID.randomUUID().toString();
        var response = send("", "POST", BODY, true, "Idempotency-Key", key);
        assertEquals(201, response.statusCode());
        assertEquals(
                "/api/admin/counter-sales/3",
                response.headers().firstValue("Location").orElseThrow());
        assertEquals(UUID.fromString(key), sales.key);
        assertEquals(7L, sales.actor);
        assertEquals(
                List.of(4L, 9L),
                sales.request.items().stream()
                        .map(CounterSaleRequest.Item::variantId)
                        .toList());
        assertEquals("Joana", sales.request.customerName());
        assertEquals(new BigDecimal("214.80"), sales.request.expectedTotal());
        assertEquals(403, send("", "POST", BODY, false, "Idempotency-Key", key).statusCode());
        assertEquals(400, send("", "POST", BODY, true).statusCode());
        assertEquals(1, sales.calls);
    }

    @Test
    void customerCannotSeeOrRegisterSales() throws Exception {
        auth.role = "CUSTOMER";
        assertEquals(403, send("", "GET", null, false).statusCode());
        assertEquals(403, create(BODY).statusCode());
        assertEquals(0, sales.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"items\":[],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1},{\"variantId\":9,\"quantity\":2}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":0}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1001}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1.5}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":\"9\",\"quantity\":1}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1,\"price\":1}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1}],\"paymentMethod\":\"BOLETO\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":10.001}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"notes\":null,\"expectedTotal\":0}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1}],\"paymentMethod\":\"PIX\",\"customerName\":null,\"expectedTotal\":10}",
                "{\"items\":[{\"variantId\":9,\"quantity\":1}],\"paymentMethod\":\"PIX\",\"customerName\":\"Ana\\u0000\",\"notes\":null,\"expectedTotal\":10}"
            })
    void invalidSalesAreRejected(String body) throws Exception {
        var response = create(body);
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("INVALID_COUNTER_SALE"));
        assertEquals(0, sales.calls);
    }

    @Test
    void listDetailAndRecovery() throws Exception {
        assertEquals(200, send("?page=2", "GET", null, false).statusCode());
        assertEquals(2, sales.page);
        assertEquals(400, send("?page=0", "GET", null, false).statusCode());
        assertEquals(400, send("?status=x", "GET", null, false).statusCode());
        assertEquals(200, send("/3", "GET", null, false).statusCode());
        String key = UUID.randomUUID().toString();
        assertEquals(200, send("/by-key/" + key, "GET", null, false).statusCode());
        assertEquals(UUID.fromString(key), sales.key);
        assertEquals(400, send("/by-key/abc", "GET", null, false).statusCode());
        assertEquals(405, send("/3", "POST", "{}", true).statusCode());
        assertEquals(400, send("/0", "GET", null, false).statusCode());
        assertEquals(3, sales.calls);
    }

    @Test
    void databaseFailureDoesNotLeakDetails() throws Exception {
        sales.fail = true;
        var response = create(BODY);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("SQL_SECRET"));
    }
}
