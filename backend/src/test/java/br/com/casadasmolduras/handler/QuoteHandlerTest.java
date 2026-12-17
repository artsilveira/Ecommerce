package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.*;
import br.com.casadasmolduras.security.*;
import br.com.casadasmolduras.service.AuthenticationService;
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

class QuoteHandlerTest {
    static final String TOKEN = SessionTokens.create(), PATH = "/api/quotes", ADMIN = "/api/admin/quotes";
    static final String BODY =
            "{\"productType\":\"FRAME\",\"widthCm\":30.00,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"desiredFinish\":\" Preto \",\"requiresPrinting\":true,\"notes\":\" Arte física. \"}";

    static class Auth extends AuthenticationService {
        String role = "CUSTOMER";
        boolean verified = true;

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Cliente", "cliente@exemplo.test", role, verified);
        }
    }

    @Test
    void unverifiedEmailCannotRequestQuoteButStillSeesTheList() throws Exception {
        auth.verified = false;
        var response = send(
                PATH, "POST", BODY, true, "Idempotency-Key", UUID.randomUUID().toString());
        assertEquals(403, response.statusCode());
        assertTrue(response.body().contains("EMAIL_NOT_VERIFIED"));
        assertTrue(response.body().contains("cliente@exemplo.test"));
        assertEquals(200, send(PATH, "GET", "", true).statusCode());
    }

    HttpServer server;
    HttpClient client;
    String base;
    Repository quotes;
    Auth auth;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        quotes = new Repository();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var guard = new SessionGuard(auth, new AuthSettings(base, false));
        server.createContext(PATH, new QuoteHandler(quotes, guard, false));
        server.createContext(ADMIN, new QuoteHandler(quotes, guard, true));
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

    HttpResponse<String> create(String body) throws Exception {
        return send(
                PATH, "POST", body, true, "Idempotency-Key", UUID.randomUUID().toString());
    }

    @Test
    void requiresAuthenticationAndBindsCustomerScope() throws Exception {
        assertEquals(401, send(PATH, "GET", "", false).statusCode());
        assertEquals(
                401,
                send(
                                PATH,
                                "POST",
                                BODY,
                                false,
                                "Idempotency-Key",
                                UUID.randomUUID().toString())
                        .statusCode());
        assertEquals(200, send(PATH, "GET", "", true).statusCode());
        assertEquals(7, quotes.scope);
        assertEquals(200, send(PATH + "/9", "GET", "", true).statusCode());
        assertEquals(7, quotes.scope);
        assertEquals(
                200,
                send(PATH + "/by-key/" + UUID.randomUUID(), "GET", "", true).statusCode());
        assertEquals(7, quotes.scope);
    }

    @Test
    void administrativeAccessIsRecheckedAndReadOnly() throws Exception {
        assertEquals(403, send(ADMIN, "GET", "", true).statusCode());
        assertEquals(403, send(ADMIN + "/9", "GET", "", true).statusCode());
        assertEquals(0, quotes.calls);
        auth.role = "ADMIN";
        assertEquals(200, send(ADMIN, "GET", "", true).statusCode());
        assertNull(quotes.scope);
        assertEquals(200, send(ADMIN + "/9", "GET", "", true).statusCode());
        assertNull(quotes.scope);
        assertEquals(405, send(ADMIN, "POST", BODY, true).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(403, send(ADMIN, "GET", "", true).statusCode());
    }

    @Test
    void createsNormalizedRequestAndPreservesReplayCode() throws Exception {
        var response = create(BODY);
        assertEquals(201, response.statusCode());
        assertEquals(7, quotes.scope);
        assertEquals(new BigDecimal("30.00"), quotes.request.widthCm());
        assertEquals(new BigDecimal("40.00"), quotes.request.heightCm());
        assertEquals("Preto", quotes.request.desiredFinish());
        assertEquals("Arte física.", quotes.request.notes());
        assertFalse(quotes.request.requiresManualReview());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        quotes.replay = true;
        assertEquals(200, create(BODY).statusCode());
        quotes.replay = false;
        assertEquals(201, create(BODY.replace("30.00", "0.01")).statusCode());
        assertTrue(quotes.request.requiresManualReview());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "null",
                "{\"userId\":1}",
                "{\"productType\":\"FRAME\"}",
                "{\"productType\":\"FRAME\",\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"desiredFinish\":\"Preto\",\"requiresPrinting\":true,\"notes\":\"Arte\",\"role\":\"ADMIN\"}"
            })
    void rejectsMalformedMissingOrUnknownFields(String body) throws Exception {
        assertEquals(400, create(body).statusCode());
        assertEquals(0, quotes.calls);
    }

    @Test
    void rejectsInvalidTypesDimensionsAndDuplicateFields() throws Exception {
        for (String body : List.of(
                BODY.replace("30.00", "0"),
                BODY.replace("30.00", "-1"),
                BODY.replace("30.00", "1000000"),
                BODY.replace("30.00", "1.234"),
                BODY.replace("30.00", "3e1"),
                BODY.replace("30.00", "\"30\""),
                BODY.replace("\"FRAME\"", "\"MIRROR\""),
                BODY.replace("\"FRAME\"", "\"OTHER\""),
                BODY.replace("\"INTERNAL\"", "\"UNKNOWN\""),
                BODY.replace("\" Preto \"", "\" \""),
                BODY.replace("\" Arte física. \"", "null"),
                BODY.replace("\" Arte física. \"", "\"\\uD800\""),
                BODY.replace("\"heightCm\":40", "\"widthCm\":20,\"heightCm\":40"),
                BODY.replace("\"requiresPrinting\":true", "\"requiresPrinting\":\"true\""),
                BODY + "{}")) {
            assertEquals(400, create(body).statusCode(), body);
        }
        assertEquals(0, quotes.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "page=0",
                "page=1.5",
                "page=2147483648",
                "page=1&page=2",
                "page=1&%70age=2",
                "status=",
                "status=PAID",
                "userId=1",
                "page=1&"
            })
    void rejectsInvalidQueries(String query) throws Exception {
        assertEquals(400, send(PATH + "?" + query, "GET", "", true).statusCode());
        assertEquals(0, quotes.calls);
    }

    @Test
    void acceptsFiltersButRejectsQueriesOnCreationAndDetail() throws Exception {
        assertEquals(
                200, send(PATH + "?page=2&status=RECEIVED", "GET", "", true).statusCode());
        assertEquals(new QuoteFilter(2, "RECEIVED"), quotes.filter);
        assertEquals(
                400,
                send(
                                PATH + "?page=1",
                                "POST",
                                BODY,
                                true,
                                "Idempotency-Key",
                                UUID.randomUUID().toString())
                        .statusCode());
        assertEquals(400, send(PATH + "/9?status=RECEIVED", "GET", "", true).statusCode());
    }

    @Test
    void csrfOriginAndIdempotencyKeyAreMandatory() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + PATH))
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
        assertEquals(400, send(PATH, "POST", BODY, true).statusCode());
        assertEquals(
                400,
                send(PATH, "POST", BODY, true, "Idempotency-Key", "1-1-1-1-1").statusCode());
        assertEquals(413, create(" ".repeat(16385)).statusCode());
    }

    @Test
    void pathsMethodsAndFailuresStayWithinContract() throws Exception {
        assertEquals(400, send(PATH + "/0", "GET", "", true).statusCode());
        assertEquals(400, send(PATH + "/9223372036854775808", "GET", "", true).statusCode());
        assertEquals(404, send(PATH + "/9/extra", "GET", "", true).statusCode());
        assertEquals(405, send(PATH, "DELETE", "", true).statusCode());
        assertEquals(
                "GET, POST",
                send(PATH, "DELETE", "", true).headers().firstValue("Allow").orElseThrow());
        quotes.missing = true;
        assertEquals(404, send(PATH + "/9", "GET", "", true).statusCode());
        quotes.missing = false;
        quotes.fail = true;
        var result = create(BODY);
        assertEquals(500, result.statusCode());
        assertFalse(result.body().contains("SQL_SECRET"));
        quotes.fail = false;
        quotes.conflict = true;
        assertEquals(409, create(BODY).statusCode());
    }

    @Test
    void modelBoundariesAndMirrorAreExplicit() {
        var request = new QuoteRequest(
                "MIRROR", new BigDecimal("10"), new BigDecimal("100"), "EXTERNAL", "Dourado", false, "Parede.");
        assertFalse(request.requiresManualReview());
        assertTrue(
                new QuoteRequest("FRAME", new BigDecimal("100.01"), BigDecimal.TEN, "INTERNAL", "Preto", false, "Arte.")
                        .requiresManualReview());
        assertThrows(
                IllegalArgumentException.class,
                () -> new QuoteRequest(
                        "FRAME", new BigDecimal("0.001"), BigDecimal.TEN, "INTERNAL", "Preto", false, "Arte."));
        assertThrows(
                IllegalArgumentException.class,
                () -> new QuoteRequest(
                        "FRAME", BigDecimal.TEN, BigDecimal.TEN, "INTERNAL", "x".repeat(121), false, "Arte."));
        assertThrows(
                IllegalArgumentException.class,
                () -> new QuoteRequest(
                        "FRAME", BigDecimal.TEN, BigDecimal.TEN, "INTERNAL", "Preto", false, "x".repeat(2001)));
    }

    static class Repository extends QuoteRepository {
        int calls;
        Long scope;
        QuoteRequest request;
        QuoteFilter filter;
        boolean replay, fail, conflict, missing;

        QuoteDetail quote() {
            return new QuoteDetail(
                    9,
                    "FRAME",
                    new BigDecimal("30.00"),
                    new BigDecimal("40.00"),
                    "INTERNAL",
                    "Preto",
                    true,
                    "Arte física.",
                    "RECEIVED",
                    null,
                    "2026-12-15T12:00:00Z",
                    false,
                    new QuoteDetail.Customer(7, "Cliente", "cliente@exemplo.test"));
        }

        @Override
        public Creation create(long user, UUID key, QuoteRequest request) throws SQLException {
            calls++;
            scope = user;
            this.request = request;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            if (conflict) throw new ApiException(409, "QUOTE_IDEMPOTENCY_CONFLICT", "Confirmação divergente.");
            return new Creation(quote(), replay);
        }

        @Override
        public QuoteDetail find(Long user, long id) {
            calls++;
            scope = user;
            if (missing) throw new ApiException(404, "QUOTE_NOT_FOUND", "Não encontrada.");
            return quote();
        }

        @Override
        public QuoteDetail findByKey(long user, UUID key) {
            calls++;
            scope = user;
            return quote();
        }

        @Override
        public QuotePage list(Long user, QuoteFilter filter) {
            calls++;
            scope = user;
            this.filter = filter;
            return new QuotePage(List.of(quote()), filter.page(), 20, false);
        }
    }
}
