package br.com.casadasmolduras.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import com.sun.net.httpserver.HttpExchange;
import java.nio.charset.CharacterCodingException;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class HttpHelpersTest {
    private static final String KEY = "123e4567-e89b-12d3-a456-426614174000";

    @Test
    void idempotencyKeyNeedsExactlyOneValidHeader() {
        assertEquals(
                UUID.fromString(KEY), Idempotency.key(new FakeExchange("POST", "/").header("Idempotency-Key", KEY)));
        assertCode(400, "INVALID_IDEMPOTENCY_KEY", () -> Idempotency.key(new FakeExchange("POST", "/")));
        assertCode(
                400,
                "INVALID_IDEMPOTENCY_KEY",
                () -> Idempotency.key(new FakeExchange("POST", "/")
                        .header("Idempotency-Key", KEY)
                        .header("Idempotency-Key", KEY)));
        assertCode(
                400,
                "INVALID_IDEMPOTENCY_KEY",
                () -> Idempotency.key(new FakeExchange("POST", "/").header("Idempotency-Key", "abc")));
        assertCode(400, "INVALID_IDEMPOTENCY_KEY", () -> Idempotency.parse(KEY + "0"));
        assertCode(400, "INVALID_IDEMPOTENCY_KEY", () -> Idempotency.parse(null));
    }

    @Test
    void jsonBodyChecksTypeSizeAndEncoding() throws Exception {
        var ok = new FakeExchange("POST", "/")
                .header("Content-Type", "application/json; charset=UTF-8")
                .body("{\"a\":\"ç\"}");
        assertEquals("{\"a\":\"ç\"}", RequestBody.json(ok, 16));
        assertCode(415, "UNSUPPORTED_MEDIA_TYPE", () -> RequestBody.json(new FakeExchange("POST", "/").body("{}"), 16));
        assertCode(
                415,
                "UNSUPPORTED_MEDIA_TYPE",
                () -> RequestBody.json(new FakeExchange("POST", "/").header("Content-Type", "text/plain"), 16));
        var large = new FakeExchange("POST", "/")
                .header("Content-Type", "application/json")
                .body(new byte[2049]);
        ApiException tooLarge = assertThrows(ApiException.class, () -> RequestBody.json(large, 2048));
        assertEquals(413, tooLarge.status());
        assertEquals("Corpo excede 2 KiB.", tooLarge.getMessage());
        var exact = new FakeExchange("POST", "/")
                .header("Content-Type", "application/json")
                .body(new byte[2048]);
        assertEquals(2048, RequestBody.json(exact, 2048).length());
        var invalid = new FakeExchange("POST", "/")
                .header("Content-Type", "application/json")
                .body(new byte[] {'"', (byte) 0xC3, '"'});
        assertThrows(CharacterCodingException.class, () -> RequestBody.json(invalid, 16));
    }

    @Test
    void emptyBodyIsRequiredWhenAsked() throws Exception {
        RequestBody.requireEmpty(new FakeExchange("POST", "/"), "Sem corpo.");
        assertCode(
                400,
                "INVALID_REQUEST",
                () -> RequestBody.requireEmpty(new FakeExchange("POST", "/").body("x"), "Sem corpo."));
    }

    @Test
    void pathIdsArePositiveLongs() {
        assertEquals(42L, PathIds.parse("42", "INVALID_ID", "Id inválido."));
        for (String value : new String[] {null, "", "0", "01", "-1", "1.5", "abc", "99999999999999999999"})
            assertCode(400, "INVALID_ID", () -> PathIds.parse(value, "INVALID_ID", "Id inválido."));
    }

    @Test
    void queryParamsRejectUnknownRepeatedEmptyAndMalformed() {
        assertEquals(Map.of(), QueryParams.parse(null, Set.of("page")));
        assertEquals(Map.of(), QueryParams.parse("", Set.of("page")));
        assertEquals(
                Map.of("page", "2", "q", "moldura azul"),
                QueryParams.parse("page=2&q=moldura+azul", Set.of("page", "q")));
        for (String query : new String[] {"x=1", "page=1&page=2", "page=", "page", "page=1&", "page=1=2", "page=%zz"})
            assertThrows(IllegalArgumentException.class, () -> QueryParams.parse(query, Set.of("page")), query);
    }

    @Test
    void pageDefaultsToOneAndFitsInAnInt() {
        assertEquals(1, QueryParams.page(Map.of()));
        assertEquals(7, QueryParams.page(Map.of("page", "7")));
        assertEquals(Integer.MAX_VALUE, QueryParams.page(Map.of("page", "2147483647")));
        for (String page : new String[] {"0", "-1", "01", "a", "2147483648", "99999999999"})
            assertThrows(IllegalArgumentException.class, () -> QueryParams.page(Map.of("page", page)), page);
    }

    @Test
    void queryPresenceIgnoresEmptyQuery() {
        assertFalse(QueryParams.present(new FakeExchange("GET", "/api/orders")));
        assertFalse(QueryParams.present(new FakeExchange("GET", "/api/orders?")));
        assertTrue(QueryParams.present(new FakeExchange("GET", "/api/orders?a=1")));
    }

    @Test
    void methodsListAllowedOnes() {
        Methods.require(new FakeExchange("GET", "/"), "GET", "POST");
        var exchange = new FakeExchange("DELETE", "/");
        assertCode(405, "METHOD_NOT_ALLOWED", () -> Methods.require(exchange, "GET", "POST"));
        assertEquals("GET, POST", exchange.getResponseHeaders().getFirst("Allow"));
    }

    @Test
    void apiHandlerTurnsExceptionsIntoJsonErrors() throws Exception {
        assertError(new AuthenticationException(), 401, "UNAUTHORIZED");
        assertError(new ForbiddenRequestException(), 403, "FORBIDDEN");
        assertError(new ApiException(409, "CONFLICT", "Conflito."), 409, "CONFLICT");
        var exchange = new FakeExchange("GET", "/");
        JsonResponse.error(exchange, 409, "CONFLICT", "Conflito.");
        assertEquals("{\"error\":\"CONFLICT\",\"message\":\"Conflito.\"}", exchange.responseText());
        assertError(new SQLException("x", "08006"), 500, "INTERNAL_SERVER_ERROR");
        assertError(new IllegalStateException(), 500, "INTERNAL_SERVER_ERROR");
    }

    private static void assertError(Exception failure, int status, String code) throws Exception {
        var handler = new ApiHandler("no teste", "Falhou.") {
            @Override
            protected void dispatch(HttpExchange exchange) throws SQLException {
                if (failure instanceof SQLException sql) throw sql;
                throw (RuntimeException) failure;
            }
        };
        var exchange = new FakeExchange("GET", "/");
        handler.handle(exchange);
        assertEquals(status, exchange.getResponseCode());
        assertEquals("no-store", exchange.getResponseHeaders().getFirst("Cache-Control"));
        assertTrue(exchange.responseText().contains("\"error\":\"" + code + "\""), exchange.responseText());
        if (status == 500) assertTrue(exchange.responseText().contains("Falhou."));
    }

    private static void assertCode(int status, String code, Executable call) {
        ApiException exception = assertThrows(ApiException.class, call);
        assertEquals(status, exception.status());
        assertEquals(code, exception.code());
    }
}
