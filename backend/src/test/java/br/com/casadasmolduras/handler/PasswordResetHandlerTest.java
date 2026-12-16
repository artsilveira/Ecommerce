package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.config.PasswordResetSettings;
import br.com.casadasmolduras.mail.EmailMessage;
import br.com.casadasmolduras.mail.Mailer;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.model.UserCredentials;
import br.com.casadasmolduras.repository.PasswordResetRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.PasswordResetService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PasswordResetHandlerTest {
    private static final PasswordHasher HASHER = new PasswordHasher();
    private static final String OLD_PASSWORD = "Uma frase longa antiga!";
    private static final String NEW_PASSWORD = "Outra frase longa e nova!";
    private static final RegisteredUser USER =
            new RegisteredUser(7, "Cliente Teste", "cliente@exemplo.test", "CUSTOMER");
    private static final RegisteredUser INACTIVE =
            new RegisteredUser(8, "Conta Inativa", "inativa@exemplo.test", "CUSTOMER");
    private static final Pattern LINK =
            Pattern.compile("http://127\\.0\\.0\\.1:5173/#reset-password/([A-Za-z0-9_-]{43})");
    private HttpServer server;
    private HttpClient client;
    private String baseUrl;
    private Users users;
    private Tokens tokens;
    private Outbox outbox;

    @BeforeEach
    void start() throws Exception {
        users = new Users();
        tokens = new Tokens();
        outbox = new Outbox();
        var settings = new PasswordResetSettings("http://127.0.0.1:5173/#reset-password/", Duration.ofMinutes(30), 3);
        var service = new PasswordResetService(users, tokens, HASHER, outbox, settings, Runnable::run);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/api/auth/password-reset",
                new PasswordResetHandler(
                        service, new AuthSettings(baseUrl, false), new AuthThrottle(Clock.systemUTC(), false)));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stop() {
        try {
            if (client != null) client.close();
        } finally {
            if (server != null) server.stop(0);
        }
    }

    @Test
    void requestForKnownAccountSendsLinkAndStoresOnlyHash() throws Exception {
        var response = post("request", "{\"email\":\"  Cliente@Exemplo.TEST \"}");
        assertEquals(202, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(
                PasswordResetHandler.REQUEST_MESSAGE,
                json(response).get("message").getAsString());
        assertEquals(1, outbox.sent.size());
        EmailMessage email = outbox.sent.getFirst();
        assertEquals(USER.email(), email.to());
        assertTrue(email.subject().contains("Redefinição de senha"));
        assertTrue(email.body().contains("Olá, Cliente Teste."));
        assertTrue(email.body().contains("30 minutos"));
        String token = token(email);
        assertTrue(tokens.entries.containsKey(SessionTokens.hash(token)));
        assertFalse(tokens.entries.containsKey(token));
        assertFalse(response.body().contains(token));
    }

    @Test
    void unknownAndInactiveAccountsReceiveTheSameResponseWithoutEmail() throws Exception {
        var known = post("request", "{\"email\":\"cliente@exemplo.test\"}");
        var unknown = post("request", "{\"email\":\"ninguem@exemplo.test\"}");
        var inactive = post("request", "{\"email\":\"inativa@exemplo.test\"}");
        assertEquals(202, unknown.statusCode());
        assertEquals(202, inactive.statusCode());
        assertEquals(known.body(), unknown.body());
        assertEquals(known.body(), inactive.body());
        assertEquals(1, outbox.sent.size());
        assertEquals(USER.email(), outbox.sent.getFirst().to());
    }

    @Test
    void hourlyLimitStopsNewEmailsWithoutChangingTheResponse() throws Exception {
        for (int attempt = 0; attempt < 5; attempt++) {
            var response = post("request", "{\"email\":\"cliente@exemplo.test\"}");
            assertEquals(202, response.statusCode());
            assertEquals(
                    PasswordResetHandler.REQUEST_MESSAGE,
                    json(response).get("message").getAsString());
        }
        assertEquals(3, outbox.sent.size());
    }

    @Test
    void newRequestInvalidatesPreviousLink() throws Exception {
        post("request", "{\"email\":\"cliente@exemplo.test\"}");
        post("request", "{\"email\":\"cliente@exemplo.test\"}");
        String first = token(outbox.sent.get(0));
        String second = token(outbox.sent.get(1));
        assertEquals(400, confirm(first, NEW_PASSWORD).statusCode());
        assertEquals(200, confirm(second, NEW_PASSWORD).statusCode());
    }

    @Test
    void confirmChangesPasswordRevokesSessionsAndConsumesToken() throws Exception {
        post("request", "{\"email\":\"cliente@exemplo.test\"}");
        String token = token(outbox.sent.getFirst());
        var response = confirm(token, NEW_PASSWORD);
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age=0"));
        assertTrue(HASHER.verify(NEW_PASSWORD, users.hash));
        assertFalse(HASHER.verify(OLD_PASSWORD, users.hash));
        assertEquals(1, tokens.revokedSessions);
        var again = confirm(token, "Mais uma frase longa nova!");
        assertEquals(400, again.statusCode());
        assertEquals("INVALID_RESET_TOKEN", json(again).get("error").getAsString());
        assertTrue(HASHER.verify(NEW_PASSWORD, users.hash));
    }

    @Test
    void expiredUnknownAndMalformedTokensShareTheSameAnswer() throws Exception {
        post("request", "{\"email\":\"cliente@exemplo.test\"}");
        String token = token(outbox.sent.getFirst());
        tokens.expireAll();
        var expired = confirm(token, NEW_PASSWORD);
        var unknown = confirm(SessionTokens.create(), NEW_PASSWORD);
        var malformed = confirm("abc", NEW_PASSWORD);
        for (var response : List.of(expired, unknown, malformed)) {
            assertEquals(400, response.statusCode());
            assertEquals(expired.body(), response.body());
        }
        assertTrue(HASHER.verify(OLD_PASSWORD, users.hash));
    }

    @Test
    void weakPasswordIsRejectedAndTokenRemainsUsable() throws Exception {
        post("request", "{\"email\":\"cliente@exemplo.test\"}");
        String token = token(outbox.sent.getFirst());
        var weak = confirm(token, "curta");
        assertEquals(400, weak.statusCode());
        assertEquals("INVALID_PASSWORD", json(weak).get("error").getAsString());
        assertEquals(400, confirm(token, " ".repeat(20)).statusCode());
        var common = confirm(token, "123456789012345");
        assertEquals(400, common.statusCode());
        assertEquals("WEAK_PASSWORD", json(common).get("error").getAsString());
        assertEquals(200, confirm(token, NEW_PASSWORD).statusCode());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "[]",
                "{}",
                "{\"email\":1}",
                "{\"email\":\"sem-arroba\"}",
                "{\"email\":\"a@b.c\",\"role\":\"ADMIN\"}",
                "{\"email\":\"a@b.c\",\"email\":\"d@e.f\"}",
                "{\"email\":\"a@b.c\"} {}"
            })
    void invalidRequestBodiesAreRejected(String body) throws Exception {
        var response = post("request", body);
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_PASSWORD_RESET", json(response).get("error").getAsString());
        assertTrue(outbox.sent.isEmpty());
    }

    @Test
    void invalidConfirmBodiesAreRejected() throws Exception {
        assertEquals(400, post("confirm", "{\"token\":\"x\"}").statusCode());
        assertEquals(
                400,
                post("confirm", "{\"token\":\"x\",\"password\":\"y\",\"userId\":7}")
                        .statusCode());
        assertEquals(400, post("confirm", "{\"token\":1,\"password\":\"y\"}").statusCode());
    }

    @Test
    void protocolRulesMatchTheOtherAuthenticationRoutes() throws Exception {
        assertEquals(
                405,
                send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/password-reset/request"))
                                .GET())
                        .statusCode());
        assertEquals(404, post("other", "{}").statusCode());
        assertEquals(
                400,
                send(builder("request?x=1", "{\"email\":\"cliente@exemplo.test\"}"))
                        .statusCode());
        assertEquals(
                415,
                send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/password-reset/request"))
                                .header("Content-Type", "text/plain")
                                .POST(HttpRequest.BodyPublishers.ofString("{}")))
                        .statusCode());
        assertEquals(
                413,
                post("request", "{\"email\":\"" + "a".repeat(17000) + "\"}").statusCode());
        assertEquals(
                403,
                send(builder("request", "{\"email\":\"cliente@exemplo.test\"}").header("Origin", "http://evil.example"))
                        .statusCode());
        assertEquals(
                403,
                send(builder("request", "{\"email\":\"cliente@exemplo.test\"}").header("Sec-Fetch-Site", "cross-site"))
                        .statusCode());
        assertEquals(
                202,
                send(builder("request", "{\"email\":\"cliente@exemplo.test\"}").header("Origin", baseUrl))
                        .statusCode());
    }

    @Test
    void databaseFailureDuringConfirmReturnsGenericError() throws Exception {
        tokens.fail = true;
        var response = confirm(SessionTokens.create(), NEW_PASSWORD);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("DB_DETAIL_SENTINEL"));
    }

    @Test
    void failuresWhileSendingKeepTheNeutralResponse() throws Exception {
        tokens.fail = true;
        assertEquals(
                202, post("request", "{\"email\":\"cliente@exemplo.test\"}").statusCode());
        tokens.fail = false;
        outbox.fail = true;
        assertEquals(
                202, post("request", "{\"email\":\"cliente@exemplo.test\"}").statusCode());
        assertTrue(outbox.sent.isEmpty());
    }

    @Test
    void requestsFromTheSameAddressAreLimited() throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            assertEquals(
                    202, post("request", "{\"email\":\"ninguem@exemplo.test\"}").statusCode());
        }
        var blocked = post("request", "{\"email\":\"cliente@exemplo.test\"}");
        assertEquals(429, blocked.statusCode());
        assertTrue(blocked.body().contains("TOO_MANY_ATTEMPTS"));
        assertEquals("900", blocked.headers().firstValue("Retry-After").orElseThrow());
        assertTrue(outbox.sent.isEmpty());
    }

    private HttpResponse<String> confirm(String token, String password) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("token", token);
        body.addProperty("password", password);
        return post("confirm", body.toString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return send(builder(path, body));
    }

    private HttpRequest.Builder builder(String path, String body) {
        return HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/password-reset/" + path))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    }

    private HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static String token(EmailMessage email) {
        Matcher matcher = LINK.matcher(email.body());
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private static class Users extends UserRepository {
        String hash = HASHER.hash(OLD_PASSWORD);

        @Override
        public Optional<UserCredentials> findCredentialsByEmail(String email) {
            if (email.equals(USER.email())) return Optional.of(new UserCredentials(USER, hash, true));
            if (email.equals(INACTIVE.email())) return Optional.of(new UserCredentials(INACTIVE, hash, false));
            return Optional.empty();
        }
    }

    private class Tokens extends PasswordResetRepository {
        private record Entry(long userId, boolean expired, boolean used, boolean invalidated) {}

        final Map<String, Entry> entries = new HashMap<>();
        int requests;
        int revokedSessions;
        boolean fail;

        @Override
        public boolean create(long userId, String tokenHash, Duration validity, int hourlyLimit) throws SQLException {
            if (fail) throw new SQLException("DB_DETAIL_SENTINEL", "08006");
            if (requests >= hourlyLimit) return false;
            requests++;
            entries.replaceAll((hash, entry) -> entry.userId() == userId && !entry.used()
                    ? new Entry(userId, entry.expired(), false, true)
                    : entry);
            entries.put(tokenHash, new Entry(userId, false, false, false));
            return true;
        }

        @Override
        public boolean resetPassword(String tokenHash, String passwordHash) throws SQLException {
            if (fail) throw new SQLException("DB_DETAIL_SENTINEL", "08006");
            Entry entry = entries.get(tokenHash);
            if (entry == null || entry.expired() || entry.used() || entry.invalidated()) return false;
            users.hash = passwordHash;
            entries.put(tokenHash, new Entry(entry.userId(), false, true, false));
            entries.replaceAll((hash, other) -> other.userId() == entry.userId() && !other.used()
                    ? new Entry(other.userId(), other.expired(), false, true)
                    : other);
            revokedSessions++;
            return true;
        }

        void expireAll() {
            entries.replaceAll((hash, entry) -> new Entry(entry.userId(), true, entry.used(), entry.invalidated()));
        }
    }

    private static class Outbox implements Mailer {
        final List<EmailMessage> sent = new ArrayList<>();
        boolean fail;

        @Override
        public void send(EmailMessage message) throws IOException {
            if (fail) throw new IOException("falha simulada");
            sent.add(message);
        }
    }
}
