package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.ServerBusyException;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.model.UserCredentials;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AuthHandlerTest {
    private static final String PASSWORD = "Uma frase longa de teste!";
    private static final PasswordHasher HASHER = new PasswordHasher();
    private static final String HASH = HASHER.hash(PASSWORD);
    private static final RegisteredUser USER = new RegisteredUser(7, "Cliente", "cliente@exemplo.test", "CUSTOMER");
    private final Gson gson = new Gson();
    private HttpServer server;
    private HttpClient client;
    private String baseUrl;
    private Users users;
    private Sessions sessions;
    private MutableClock clock;
    private AuthenticationService service;
    private AuthThrottle throttle;

    @BeforeEach
    void startServer() throws Exception {
        clock = new MutableClock();
        users = new Users();
        sessions = new Sessions(clock, users);
        service = new AuthenticationService(users, sessions, HASHER, clock);
        throttle = new AuthThrottle(clock, false);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/api/auth", new AuthHandler(service, new AuthSettings(baseUrl, false), throttle));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        try {
            if (client != null) client.close();
        } finally {
            if (server != null) server.stop(0);
        }
    }

    @Test
    void loginIssuesProtectedCookieAndOnlyPersistsItsHash() throws Exception {
        var response = login(null);
        assertEquals(200, response.statusCode());
        String header = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Strict"));
        assertTrue(header.contains("Path=/"));
        assertTrue(header.contains("Max-Age=28800"));
        assertFalse(header.contains("; Secure"));
        String raw = token(response);
        assertTrue(sessions.entries.containsKey(SessionTokens.hash(raw)));
        assertFalse(sessions.entries.containsKey(raw));
        assertFalse(response.body().contains(raw));
        assertFalse(response.body().contains(HASH));
        assertFalse(response.body().contains(PASSWORD));
        assertEquals(
                "CUSTOMER", json(response).getAsJsonObject("user").get("role").getAsString());
        assertTrue(SessionTokens.validCsrf(raw, csrf(response)));
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void meReturnsCurrentUserAndSessionBoundCsrf() throws Exception {
        var login = login(null);
        var response = request("/api/auth/me", "GET", "", cookie(login));
        assertEquals(200, response.statusCode());
        assertEquals(
                USER.email(),
                json(response).getAsJsonObject("user").get("email").getAsString());
        assertEquals(csrf(login), csrf(response));
        assertTrue(response.headers().firstValue("Set-Cookie").isEmpty());
    }

    @Test
    void successfulLogoutRevokesSessionAndClearsCookie() throws Exception {
        var login = login(null);
        var response = request("/api/auth/logout", "POST", "", cookie(login), "X-CSRF-Token", csrf(login));
        assertEquals(204, response.statusCode());
        assertEquals("", response.body());
        assertTrue(response.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age=0"));
        assertEquals(401, request("/api/auth/me", "GET", "", cookie(login)).statusCode());
    }

    @Test
    void logoutRequiresCorrectCsrfAndKeepsSessionOnRejection() throws Exception {
        var login = login(null);
        assertEquals(403, request("/api/auth/logout", "POST", "", cookie(login)).statusCode());
        assertEquals(
                403,
                request("/api/auth/logout", "POST", "", cookie(login), "X-CSRF-Token", SessionTokens.create())
                        .statusCode());
        assertEquals(200, request("/api/auth/me", "GET", "", cookie(login)).statusCode());
    }

    @Test
    void rejectsExpiredRevokedAndInactiveSessions() throws Exception {
        var login = login(null);
        users.active = false;
        assertEquals(401, request("/api/auth/me", "GET", "", cookie(login)).statusCode());
        users.active = true;
        clock.now = clock.now.plus(Duration.ofHours(8));
        assertEquals(401, request("/api/auth/me", "GET", "", cookie(login)).statusCode());
        clock.now = clock.now.minus(Duration.ofHours(8));
        sessions.revoke(SessionTokens.hash(token(login)));
        assertEquals(401, request("/api/auth/me", "GET", "", cookie(login)).statusCode());
    }

    @Test
    void newLoginRotatesAndRevokesPreviousToken() throws Exception {
        var first = login(null);
        var second = login(cookie(first));
        assertEquals(200, second.statusCode());
        assertNotEquals(token(first), token(second));
        assertEquals(401, request("/api/auth/me", "GET", "", cookie(first)).statusCode());
        assertEquals(200, request("/api/auth/me", "GET", "", cookie(second)).statusCode());
    }

    @Test
    void wrongPasswordUnknownEmailAndInactiveAccountShareResponse() throws Exception {
        var wrong = request("/api/auth/login", "POST", body(USER.email(), "Senha incorreta de teste"), null);
        var unknown = request("/api/auth/login", "POST", body("inexistente@exemplo.test", PASSWORD), null);
        users.active = false;
        var inactive = login(null);
        assertEquals(401, wrong.statusCode());
        assertEquals(401, unknown.statusCode());
        assertEquals(401, inactive.statusCode());
        assertEquals(json(wrong), json(unknown));
        assertEquals(json(wrong), json(inactive));
        assertTrue(sessions.entries.isEmpty());
        assertTrue(wrong.headers().firstValue("Set-Cookie").isEmpty());
    }

    @Test
    void failedLoginDoesNotRevokeExistingSession() throws Exception {
        var login = login(null);
        assertEquals(
                401,
                request("/api/auth/login", "POST", body(USER.email(), "Senha incorreta de teste"), cookie(login))
                        .statusCode());
        assertEquals(200, request("/api/auth/me", "GET", "", cookie(login)).statusCode());
    }

    @Test
    void rejectsMissingInvalidAndDuplicateSessionCookies() throws Exception {
        assertEquals(401, request("/api/auth/me", "GET", "", null).statusCode());
        assertEquals(
                401, request("/api/auth/me", "GET", "", "casa_session=invalid").statusCode());
        var login = login(null);
        assertEquals(
                401,
                request("/api/auth/me", "GET", "", cookie(login) + "; " + cookie(login))
                        .statusCode());
        assertEquals(
                401,
                request("/api/auth/me", "GET", "", "casa_session=" + SessionTokens.create())
                        .statusCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://attacker.test", "null"})
    void rejectsUntrustedOriginBeforeCredentialLookup(String origin) throws Exception {
        var response = request("/api/auth/login", "POST", body(USER.email(), PASSWORD), null, "Origin", origin);
        assertEquals(403, response.statusCode());
        assertEquals(0, users.calls);
    }

    @Test
    void acceptsConfiguredOriginButRejectsCrossSiteFetch() throws Exception {
        assertEquals(
                200,
                request("/api/auth/login", "POST", body(USER.email(), PASSWORD), null, "Origin", baseUrl)
                        .statusCode());
        assertEquals(
                403,
                request("/api/auth/login", "POST", body(USER.email(), PASSWORD), null, "Sec-Fetch-Site", "cross-site")
                        .statusCode());
    }

    @Test
    void secureConfigurationSetsSecureCookie() throws Exception {
        server.removeContext("/api/auth");
        server.createContext(
                "/api/auth",
                new AuthHandler(
                        service, new AuthSettings("https://loja.example", true), new AuthThrottle(clock, false)));
        assertTrue(login(null).headers().firstValue("Set-Cookie").orElseThrow().contains("; Secure"));
        assertThrows(IllegalArgumentException.class, () -> new AuthSettings("https://loja.example", false));
        assertThrows(IllegalArgumentException.class, () -> new AuthSettings("https://loja.example/path", true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "[]", "null", "{", "{email:'a'}", "{\"email\":null,\"password\":42}"})
    void rejectsMalformedLoginJson(String body) throws Exception {
        assertEquals(400, request("/api/auth/login", "POST", body, null).statusCode());
        assertEquals(0, users.calls);
    }

    @Test
    void rejectsExtraDuplicateFieldsAndTrailingJson() throws Exception {
        var data = JsonParser.parseString(body(USER.email(), PASSWORD)).getAsJsonObject();
        data.addProperty("role", "ADMIN");
        assertEquals(
                400, request("/api/auth/login", "POST", gson.toJson(data), null).statusCode());
        String json = body(USER.email(), PASSWORD);
        assertEquals(400, request("/api/auth/login", "POST", json + "{}", null).statusCode());
        assertEquals(
                400,
                request(
                                "/api/auth/login",
                                "POST",
                                json.replace("\"email\":", "\"email\":\"outro@exemplo.test\",\"email\":"),
                                null)
                        .statusCode());
        assertEquals(0, users.calls);
    }

    @Test
    void validatesBodyLimitsAndMethodContract() throws Exception {
        assertEquals(
                413, request("/api/auth/login", "POST", " ".repeat(16385), null).statusCode());
        assertEquals(
                400,
                request("/api/auth/login", "POST", body(USER.email(), "a".repeat(129)), null)
                        .statusCode());
        assertEquals(400, request("/api/auth/login?email=x", "POST", "{}", null).statusCode());
        var method = request("/api/auth/login", "GET", "", null);
        assertEquals(405, method.statusCode());
        assertEquals("POST", method.headers().firstValue("Allow").orElseThrow());
        assertEquals(405, request("/api/auth/me", "POST", "{}", null).statusCode());
        assertEquals(404, request("/api/auth/login/extra", "POST", "{}", null).statusCode());
    }

    @Test
    void normalizesEmailAndHidesDatabaseErrors() throws Exception {
        assertEquals(
                200,
                request("/api/auth/login", "POST", body(" CLIENTE@EXEMPLO.TEST ", PASSWORD), null)
                        .statusCode());
        users.fail = true;
        var response = login(null);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("DB_DETAIL_SENTINEL"));
        assertFalse(response.body().contains(PASSWORD));
    }

    @Test
    void repeatedFailuresBlockTheEmailUntilTheWindowEnds() throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            assertEquals(
                    401,
                    request("/api/auth/login", "POST", body(USER.email(), "Senha errada de teste!!"), null)
                            .statusCode());
        }
        var blocked = login(null);
        assertEquals(429, blocked.statusCode());
        assertEquals("TOO_MANY_ATTEMPTS", json(blocked).get("error").getAsString());
        assertEquals("900", blocked.headers().firstValue("Retry-After").orElseThrow());
        assertFalse(blocked.headers().firstValue("Set-Cookie").isPresent());
        assertEquals(
                401,
                request("/api/auth/login", "POST", body("outra@exemplo.test", PASSWORD), null)
                        .statusCode());
        clock.now = clock.now.plus(Duration.ofMinutes(15));
        assertEquals(200, login(null).statusCode());
    }

    @Test
    void failuresFromOneAddressDoNotLockTheAccountElsewhere() throws Exception {
        server.removeContext("/api/auth");
        server.createContext(
                "/api/auth", new AuthHandler(service, new AuthSettings(baseUrl, false), new AuthThrottle(clock, true)));
        for (int attempt = 0; attempt < 10; attempt++)
            request(
                    "/api/auth/login",
                    "POST",
                    body(USER.email(), "Senha errada de teste!!"),
                    null,
                    "X-Forwarded-For",
                    "2001:db8:0:1::" + attempt);
        assertEquals(
                429,
                request(
                                "/api/auth/login",
                                "POST",
                                body(USER.email(), PASSWORD),
                                null,
                                "X-Forwarded-For",
                                "2001:db8:0:1::ff")
                        .statusCode());
        assertEquals(
                200,
                request(
                                "/api/auth/login",
                                "POST",
                                body(USER.email(), PASSWORD),
                                null,
                                "X-Forwarded-For",
                                "2001:db8:0:2::1")
                        .statusCode());
        assertEquals(
                200,
                request("/api/auth/login", "POST", body(USER.email(), PASSWORD), null, "X-Forwarded-For", "203.0.113.7")
                        .statusCode());
    }

    @Test
    void invalidSessionCookieDoesNotCountAgainstTheAccount() throws Exception {
        for (int attempt = 0; attempt < 15; attempt++)
            assertEquals(
                    401,
                    request("/api/auth/login", "POST", body(USER.email(), PASSWORD), "casa_session=invalido")
                            .statusCode());
        assertEquals(200, login(null).statusCode());
    }

    @Test
    void successfulLoginClearsPreviousFailures() throws Exception {
        for (int attempt = 0; attempt < 9; attempt++)
            request("/api/auth/login", "POST", body(USER.email(), "Senha errada de teste!!"), null);
        assertEquals(200, login(null).statusCode());
        for (int attempt = 0; attempt < 9; attempt++) {
            assertEquals(
                    401,
                    request("/api/auth/login", "POST", body(USER.email(), "Senha errada de teste!!"), null)
                            .statusCode());
        }
        assertEquals(200, login(null).statusCode());
    }

    @Test
    void addressLimitCountsEveryLoginRequest() throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            assertEquals(400, request("/api/auth/login", "POST", "{}", null).statusCode());
        }
        var blocked = login(null);
        assertEquals(429, blocked.statusCode());
        assertTrue(Long.parseLong(blocked.headers().firstValue("Retry-After").orElseThrow()) > 0);
        assertEquals(0, users.calls);
    }

    @Test
    void busyPasswordHashingAnswersServiceUnavailable() throws Exception {
        var busy = new PasswordHasher() {
            @Override
            public boolean verify(String password, String encodedHash) {
                throw new ServerBusyException();
            }
        };
        server.removeContext("/api/auth");
        server.createContext(
                "/api/auth",
                new AuthHandler(
                        new AuthenticationService(users, sessions, busy, clock),
                        new AuthSettings(baseUrl, false),
                        throttle));
        var response = login(null);
        assertEquals(503, response.statusCode());
        assertEquals("SERVER_BUSY", json(response).get("error").getAsString());
        assertEquals("5", response.headers().firstValue("Retry-After").orElseThrow());
        assertTrue(sessions.entries.isEmpty());
    }

    private HttpResponse<String> login(String cookie) throws Exception {
        return request("/api/auth/login", "POST", body(USER.email(), PASSWORD), cookie);
    }

    private String body(String email, String password) {
        return gson.toJson(Map.of("email", email, "password", password));
    }

    private HttpResponse<String> request(String path, String method, String body, String cookie, String... headers)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
        if (method.equals("POST")) builder.header("Content-Type", "application/json");
        if (cookie != null) builder.header("Cookie", cookie);
        if (headers.length > 0) builder.headers(headers);
        return client.send(
                builder.method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private String cookie(HttpResponse<String> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private String token(HttpResponse<String> response) {
        return cookie(response).split("=", 2)[1];
    }

    private String csrf(HttpResponse<String> response) {
        return json(response).get("csrfToken").getAsString();
    }

    private static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-04T12:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static class Users extends UserRepository {
        boolean active = true;
        boolean fail;
        int calls;

        @Override
        public Optional<UserCredentials> findCredentialsByEmail(String email) throws SQLException {
            calls++;
            if (fail) throw new SQLException("DB_DETAIL_SENTINEL", "08006");
            return email.equals(USER.email()) ? Optional.of(new UserCredentials(USER, HASH, active)) : Optional.empty();
        }
    }

    private static class Sessions extends SessionRepository {
        private record Entry(Instant expiresAt, boolean revoked) {}

        final Map<String, Entry> entries = new HashMap<>();
        private final Clock clock;
        private final Users users;

        Sessions(Clock clock, Users users) {
            this.clock = clock;
            this.users = users;
        }

        @Override
        public void create(long userId, String hash, Instant expiry, String previousHash) {
            if (previousHash != null) revoke(previousHash);
            entries.put(hash, new Entry(expiry, false));
        }

        @Override
        public Optional<RegisteredUser> findActiveUser(String hash, Duration adminIdle, Duration customerIdle) {
            Entry entry = entries.get(hash);
            return entry != null && !entry.revoked() && entry.expiresAt().isAfter(clock.instant()) && users.active
                    ? Optional.of(USER)
                    : Optional.empty();
        }

        @Override
        public void revoke(String hash) {
            Entry entry = entries.get(hash);
            if (entry != null) entries.put(hash, new Entry(entry.expiresAt(), true));
        }
    }
}
