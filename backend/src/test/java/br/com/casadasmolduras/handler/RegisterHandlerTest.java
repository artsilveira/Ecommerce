package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.exception.EmailAlreadyRegisteredException;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.model.UserCredentials;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.service.RegistrationService;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RegisterHandlerTest {
    private static final String PASSWORD = "Uma frase longa de teste!";
    private final Gson gson = new Gson();
    private HttpServer server;
    private HttpClient client;
    private String baseUrl;
    private StubRepository repository;
    private final List<RegisteredUser> welcomed = new ArrayList<>();

    @BeforeEach
    void startServer() throws Exception {
        repository = new StubRepository();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/auth/register",
                new RegisterHandler(
                        new RegistrationService(repository, new PasswordHasher(), welcomed::add),
                        new AuthThrottle(Clock.systemUTC(), false)));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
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
    void createsCustomerWithNormalizedDataAndProtectedPassword() throws Exception {
        var response = send(
                "/api/auth/register",
                "POST",
                body("  Cliente de Teste  ", " CLIENTE@EXEMPLO.TEST ", PASSWORD),
                "application/json; charset=utf-8");
        assertEquals(201, response.statusCode());
        var user = json(response);
        assertEquals(1, user.get("id").getAsLong());
        assertEquals("Cliente de Teste", user.get("name").getAsString());
        assertEquals("cliente@exemplo.test", user.get("email").getAsString());
        assertEquals("CUSTOMER", user.get("role").getAsString());
        assertEquals(5, user.size());
        assertFalse(user.get("emailVerified").getAsBoolean());
        assertEquals(1, welcomed.size());
        assertEquals("cliente@exemplo.test", welcomed.getFirst().email());
        assertFalse(response.body().contains(PASSWORD));
        assertFalse(response.body().contains(repository.lastHash));
        assertFalse(response.headers().firstValue("Set-Cookie").isPresent());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(
                "application/json; charset=UTF-8",
                response.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(new PasswordHasher().verify(PASSWORD, repository.lastHash));
    }

    @Test
    void duplicateEmailReturns409WithoutAnotherAccount() throws Exception {
        assertEquals(
                201, post(body("Cliente", "cliente@exemplo.test", PASSWORD)).statusCode());
        var response = post(body("Outro Cliente", " CLIENTE@EXEMPLO.TEST ", PASSWORD));
        assertEquals(409, response.statusCode());
        assertEquals("EMAIL_ALREADY_REGISTERED", json(response).get("error").getAsString());
        assertEquals(1, repository.users.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456789012345", "aaaaabbbbbaaaaa", "cliente.teste.2026!", "CasaDasMolduras2026"})
    void commonOrPersonalPasswordsAreRefused(String password) throws Exception {
        var response = post(body("Cliente", "cliente.teste@exemplo.test", password));
        assertEquals(400, response.statusCode());
        assertEquals("WEAK_PASSWORD", json(response).get("error").getAsString());
        assertTrue(repository.users.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"role", "is_active", "password_hash", "id"})
    void refusesClientControlledPrivileges(String field) throws Exception {
        JsonObject request = JsonParser.parseString(body("Cliente", "cliente@exemplo.test", PASSWORD))
                .getAsJsonObject();
        request.addProperty(field, "ADMIN");
        assertInvalid(post(gson.toJson(request)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{}",
                "[]",
                "null",
                "true",
                "{",
                "{name:'Cliente'}",
                "{\"name\":null}",
                "{\"name\":1}",
                "{\"name\":{}}"
            })
    void rejectsInvalidOrIncompleteJson(String request) throws Exception {
        assertInvalid(post(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "email", "password"})
    void rejectsMissingAndNonStringFields(String field) throws Exception {
        JsonObject request = JsonParser.parseString(body("Cliente", "cliente@exemplo.test", PASSWORD))
                .getAsJsonObject();
        request.remove(field);
        assertInvalid(post(gson.toJson(request)));
        request.addProperty(field, 42);
        assertInvalid(post(gson.toJson(request)));
    }

    @Test
    void rejectsDuplicateFieldsAndTrailingJson() throws Exception {
        String request = body("Cliente", "cliente@exemplo.test", PASSWORD);
        assertInvalid(post(request.replace("\"name\":", "\"name\":\"Outro\",\"name\":")));
        assertInvalid(post(request + "{}"));
        assertInvalid(post(request.replace("\"password\":", "\"password\":\"Outro valor de senha\",\"password\":")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "sem-arroba",
                "a@@exemplo.test",
                "a@localhost",
                ".a@exemplo.test",
                "a..b@exemplo.test",
                "a@-exemplo.test",
                "a@exemplo..test"
            })
    void rejectsInvalidEmail(String email) throws Exception {
        assertInvalid(post(body("Cliente", email, PASSWORD)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "curta", "12345678901234", "               "})
    void rejectsWeakOrBlankPasswords(String password) throws Exception {
        assertInvalid(post(body("Cliente", "cliente@exemplo.test", password)));
    }

    @Test
    void validatesNameEmailAndPasswordUpperLimits() throws Exception {
        assertInvalid(post(body("a".repeat(151), "cliente@exemplo.test", PASSWORD)));
        assertInvalid(post(body("Cliente", "a".repeat(65) + "@exemplo.test", PASSWORD)));
        assertInvalid(post(body("Cliente", "cliente@exemplo.test", "a".repeat(129))));
        assertInvalid(post(body("Cliente\nOutro", "cliente@exemplo.test", PASSWORD)));
    }

    @Test
    void preservesSpacesAndUnicodeInPassword() throws Exception {
        String password = "  Uma frase com ação e espaços  ";
        var response = post(body("João", "joao@exemplo.test", password));
        assertEquals(201, response.statusCode());
        assertTrue(new PasswordHasher().verify(password, repository.lastHash));
        assertFalse(new PasswordHasher().verify(password.strip(), repository.lastHash));
    }

    @Test
    void rejectsMalformedUtf8() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[] {(byte) 0xc3, 0x28}))
                .build();
        assertInvalid(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }

    @Test
    void rejectsOversizedPayloadBeforeDatabaseAccess() throws Exception {
        var response = post(" ".repeat(16385));
        assertEquals(413, response.statusCode());
        assertEquals(0, repository.calls);
    }

    @Test
    void rejectsMissingOrUnsupportedContentType() throws Exception {
        String body = body("Cliente", "cliente@exemplo.test", PASSWORD);
        assertEquals(415, send("/api/auth/register", "POST", body, null).statusCode());
        assertEquals(415, send("/api/auth/register", "POST", body, "text/plain").statusCode());
        assertEquals(0, repository.calls);
    }

    @Test
    void rejectsWrongPathMethodAndQuery() throws Exception {
        var method = send("/api/auth/register", "GET", "", null);
        assertEquals(405, method.statusCode());
        assertEquals("POST", method.headers().firstValue("Allow").orElseThrow());
        assertEquals(
                404,
                send("/api/auth/register/extra", "POST", "{}", "application/json")
                        .statusCode());
        assertEquals(
                400,
                send("/api/auth/register?role=ADMIN", "POST", "{}", "application/json")
                        .statusCode());
        assertEquals(0, repository.calls);
    }

    @Test
    void databaseFailureDoesNotExposeInternalDetails() throws Exception {
        repository.fail = true;
        var response = post(body("Cliente", "cliente@exemplo.test", PASSWORD));
        assertEquals(500, response.statusCode());
        assertEquals("INTERNAL_SERVER_ERROR", json(response).get("error").getAsString());
        assertFalse(response.body().contains("DB_DETAIL_SENTINEL"));
        assertFalse(response.body().contains(PASSWORD));
    }

    @Test
    void registrationsFromTheSameAddressAreLimited() throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            assertEquals(400, post("{}").statusCode());
        }
        var blocked = post(body("Cliente", "cliente@exemplo.test", PASSWORD));
        assertEquals(429, blocked.statusCode());
        assertEquals("TOO_MANY_ATTEMPTS", json(blocked).get("error").getAsString());
        assertEquals("3600", blocked.headers().firstValue("Retry-After").orElseThrow());
        assertNull(repository.lastHash);
    }

    private String body(String name, String email, String password) {
        return gson.toJson(Map.of("name", name, "email", email, "password", password));
    }

    private HttpResponse<String> post(String body) throws Exception {
        return send("/api/auth/register", "POST", body, "application/json");
    }

    private HttpResponse<String> send(String path, String method, String body, String contentType) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
        if (contentType != null) builder.header("Content-Type", contentType);
        return client.send(
                builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private void assertInvalid(HttpResponse<String> response) {
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_REGISTRATION", json(response).get("error").getAsString());
        assertEquals(0, repository.calls);
    }

    private static class StubRepository extends UserRepository {
        final Map<String, RegisteredUser> users = new HashMap<>();
        int calls;
        String lastHash;
        boolean fail;

        @Override
        public RegisteredUser createCustomer(String name, String email, String passwordHash) throws SQLException {
            calls++;
            if (fail) throw new SQLException("DB_DETAIL_SENTINEL", "08006");
            lastHash = passwordHash;
            assertTrue(passwordHash.startsWith("$argon2id$"));
            if (users.containsKey(email)) throw new EmailAlreadyRegisteredException();
            var user = new RegisteredUser(users.size() + 1, name, email, "CUSTOMER", false);
            users.put(email, user);
            return user;
        }

        @Override
        public Optional<UserCredentials> findCredentialsByEmail(String email) {
            return Optional.ofNullable(users.get(email)).map(user -> new UserCredentials(user, lastHash, true));
        }
    }
}
