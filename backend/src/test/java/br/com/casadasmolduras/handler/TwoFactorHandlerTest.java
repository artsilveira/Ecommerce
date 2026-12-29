package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.model.UserCredentials;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.TwoFactorRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.security.Totp;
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

class TwoFactorHandlerTest {
    static final String PASSWORD = "Uma frase longa de teste!";
    static final PasswordHasher HASHER = new PasswordHasher();
    static final String HASH = HASHER.hash(PASSWORD);
    static final RegisteredUser ADMIN = new RegisteredUser(1, "Loja", "loja@exemplo.test", "ADMIN");
    final Gson gson = new Gson();
    HttpServer server;
    HttpClient client;
    String base;
    MutableClock clock;
    Factors factors;
    Map<String, Instant> sessions;
    String hash;

    @BeforeEach
    void start() throws Exception {
        clock = new MutableClock();
        factors = new Factors();
        sessions = new HashMap<>();
        hash = HASH;
        var users = new UserRepository() {
            @Override
            public Optional<UserCredentials> findCredentialsByEmail(String email) {
                return email.equals(ADMIN.email())
                        ? Optional.of(new UserCredentials(ADMIN, hash, true, factors.enabled))
                        : Optional.empty();
            }
        };
        var sessionRepository = new SessionRepository() {
            @Override
            public void create(long userId, String hash, Instant expiry, String previousHash) {
                sessions.put(hash, expiry);
            }

            @Override
            public Optional<RegisteredUser> findActiveUser(String hash, Duration adminIdle, Duration customerIdle) {
                Instant expiry = sessions.get(hash);
                return expiry != null && expiry.isAfter(clock.instant()) ? Optional.of(ADMIN) : Optional.empty();
            }
        };
        var service = new AuthenticationService(users, sessionRepository, factors, HASHER, clock);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var settings = new AuthSettings(base, false);
        var throttle = new AuthThrottle(clock, false);
        server.createContext("/api/auth/login", new AuthHandler(service, settings, throttle));
        server.createContext(
                "/api/auth/two-factor",
                new TwoFactorHandler(factors, new SessionGuard(service, settings), throttle, clock));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    @Test
    void adminTurnsItOnAndThenNeedsTheCodeToLogIn() throws Exception {
        var first = login();
        assertEquals(200, first.statusCode());
        String token = token(first), csrf = json(first).get("csrfToken").getAsString();
        assertFalse(json(get("/api/auth/two-factor", token)).get("enabled").getAsBoolean());

        var setup = post("/api/auth/two-factor/setup", "", token, csrf);
        assertEquals(200, setup.statusCode());
        String secret = json(setup).get("secret").getAsString();
        assertTrue(json(setup).get("uri").getAsString().startsWith("otpauth://totp/"));
        assertEquals(
                400,
                post("/api/auth/two-factor/enable", code("000000"), token, csrf).statusCode());
        assertEquals(
                200,
                post("/api/auth/two-factor/enable", code(now(secret)), token, csrf)
                        .statusCode());
        assertTrue(factors.enabled);
        assertEquals(409, post("/api/auth/two-factor/setup", "", token, csrf).statusCode());

        clock.now = clock.now.plusSeconds(30);
        var second = login();
        assertEquals(200, second.statusCode());
        assertTrue(second.headers().firstValue("Set-Cookie").isEmpty());
        assertTrue(json(second).get("twoFactorRequired").getAsBoolean());
        String challenge = json(second).get("challenge").getAsString();
        var wrong = verify(challenge, "123456".equals(now(secret)) ? "654321" : "123456");
        assertEquals(401, wrong.statusCode());
        assertEquals("INVALID_TWO_FACTOR_CODE", json(wrong).get("error").getAsString());
        var right = verify(challenge, now(secret));
        assertEquals(200, right.statusCode());
        assertTrue(SessionTokens.isValid(token(right)));
        assertEquals(
                ADMIN.email(), json(right).getAsJsonObject("user").get("email").getAsString());
        assertEquals(401, verify(challenge, now(secret)).statusCode());

        var third = login();
        var replay = verify(json(third).get("challenge").getAsString(), now(secret));
        assertEquals(401, replay.statusCode());
    }

    @Test
    void challengeExpiresAndStopsAfterFiveWrongCodes() throws Exception {
        factors.secret = Totp.newSecret();
        factors.enabled = true;
        String challenge = json(login()).get("challenge").getAsString();
        clock.now = clock.now.plus(AuthenticationService.CHALLENGE_DURATION);
        var late = verify(challenge, now(factors.secret));
        assertEquals("TWO_FACTOR_EXPIRED", json(late).get("error").getAsString());

        String other = json(login()).get("challenge").getAsString();
        String wrong = "123456".equals(now(factors.secret)) ? "654321" : "123456";
        for (int i = 0; i < AuthenticationService.CHALLENGE_ATTEMPTS; i++) verify(other, wrong);
        assertEquals(
                "TWO_FACTOR_EXPIRED",
                json(verify(other, now(factors.secret))).get("error").getAsString());
        assertTrue(sessions.isEmpty());
    }

    @Test
    void wrongCodesAreCountedPerAccountAcrossNewLogins() throws Exception {
        factors.secret = Totp.newSecret();
        factors.enabled = true;
        String wrong = "123456".equals(now(factors.secret)) ? "654321" : "123456";
        for (int login = 0; login < 2; login++) {
            String challenge = json(login()).get("challenge").getAsString();
            for (int i = 0; i < AuthenticationService.CHALLENGE_ATTEMPTS; i++)
                assertEquals(401, verify(challenge, wrong).statusCode());
        }
        var blocked = verify(json(login()).get("challenge").getAsString(), now(factors.secret));
        assertEquals(429, blocked.statusCode());
        assertTrue(sessions.isEmpty());
        clock.now = clock.now.plus(Duration.ofMinutes(15));
        assertEquals(
                200,
                verify(json(login()).get("challenge").getAsString(), now(factors.secret))
                        .statusCode());
    }

    @Test
    void aNewLoginOrPasswordChangeEndsThePendingChallenge() throws Exception {
        factors.secret = Totp.newSecret();
        factors.enabled = true;
        String first = json(login()).get("challenge").getAsString();
        String second = json(login()).get("challenge").getAsString();
        assertEquals(
                "TWO_FACTOR_EXPIRED",
                json(verify(first, now(factors.secret))).get("error").getAsString());

        hash = HASHER.hash("Outra frase longa de teste!");
        assertEquals(
                "TWO_FACTOR_EXPIRED",
                json(verify(second, now(factors.secret))).get("error").getAsString());
        assertTrue(sessions.isEmpty());
    }

    @Test
    void disablingNeedsTheCurrentCode() throws Exception {
        factors.secret = Totp.newSecret();
        factors.enabled = true;
        var login = verify(json(login()).get("challenge").getAsString(), now(factors.secret));
        String token = token(login), csrf = json(login).get("csrfToken").getAsString();
        clock.now = clock.now.plusSeconds(30);
        assertEquals(
                400,
                post("/api/auth/two-factor/disable", code("abc"), token, csrf).statusCode());
        assertEquals(
                403,
                post("/api/auth/two-factor/disable", code(now(factors.secret)), token, "x")
                        .statusCode());
        assertEquals(
                200,
                post("/api/auth/two-factor/disable", code(now(factors.secret)), token, csrf)
                        .statusCode());
        assertFalse(factors.enabled);
        assertNull(factors.secret);
    }

    String now(String secret) {
        return Totp.code(secret, Totp.step(clock.instant()));
    }

    String code(String code) {
        return gson.toJson(Map.of("code", code));
    }

    HttpResponse<String> login() throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        gson.toJson(Map.of("email", ADMIN.email(), "password", PASSWORD)))));
    }

    HttpResponse<String> verify(String challenge, String code) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base + "/api/auth/login/verify"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(Map.of("challenge", challenge, "code", code)))));
    }

    HttpResponse<String> get(String path, String token) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base + path)).header("Cookie", "casa_session=" + token));
    }

    HttpResponse<String> post(String path, String body, String token, String csrf) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + path))
                .header("Cookie", "casa_session=" + token)
                .header("Origin", base)
                .header("X-CSRF-Token", csrf)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (!body.isEmpty()) builder.header("Content-Type", "application/json");
        return send(builder);
    }

    HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    static String token(HttpResponse<String> response) {
        return response.headers()
                .firstValue("Set-Cookie")
                .orElseThrow()
                .split(";", 2)[0]
                .split("=", 2)[1];
    }

    static class Factors extends TwoFactorRepository {
        String secret;
        boolean enabled;
        Long lastStep;

        @Override
        public Optional<Status> status(long userId) {
            return Optional.of(new Status(secret, enabled));
        }

        @Override
        public boolean prepare(long userId, String value) {
            if (enabled) return false;
            secret = value;
            lastStep = null;
            return true;
        }

        @Override
        public boolean enable(long userId, String value, long step) {
            if (enabled || !value.equals(secret)) return false;
            enabled = true;
            lastStep = step;
            return true;
        }

        @Override
        public boolean useStep(long userId, long step) {
            if (!enabled || (lastStep != null && lastStep >= step)) return false;
            lastStep = step;
            return true;
        }

        @Override
        public boolean disable(long userId) {
            if (!enabled) return false;
            secret = null;
            enabled = false;
            lastStep = null;
            return true;
        }
    }

    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-29T12:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
