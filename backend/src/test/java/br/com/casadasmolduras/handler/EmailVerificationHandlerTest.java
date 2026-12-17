package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.config.EmailVerificationSettings;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.mail.EmailMessage;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.EmailVerificationRepository;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
import br.com.casadasmolduras.service.EmailVerificationService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EmailVerificationHandlerTest {
    static final String SESSION = SessionTokens.create(), LINK = SessionTokens.create();
    static final RegisteredUser USER = new RegisteredUser(5, "Nova", "nova@exemplo.test", "CUSTOMER", false);
    static final String PATH = "/api/auth/email-verification";

    static class Tokens extends EmailVerificationRepository {
        Request next = Request.CREATED;
        final List<String> created = new ArrayList<>();
        String confirmed;

        @Override
        public Request create(long userId, String tokenHash, Duration validity, int hourlyLimit) {
            assertEquals(USER.id(), userId);
            assertEquals(EmailVerificationSettings.VALIDITY, validity);
            if (next == Request.CREATED) created.add(tokenHash);
            return next;
        }

        @Override
        public boolean confirm(String tokenHash) {
            if (!SessionTokens.hash(LINK).equals(tokenHash) || confirmed != null) return false;
            confirmed = tokenHash;
            return true;
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Tokens tokens;
    List<EmailMessage> sent;
    EmailVerificationService service;

    @BeforeEach
    void setup() throws Exception {
        tokens = new Tokens();
        sent = new ArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        service = new EmailVerificationService(
                tokens,
                sent::add,
                new EmailVerificationSettings(
                        "https://loja.example/#confirm-email/",
                        EmailVerificationSettings.VALIDITY,
                        EmailVerificationSettings.HOURLY_LIMIT),
                Runnable::run);
        var auth =
                new AuthenticationService(
                        new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC()) {
                    @Override
                    public RegisteredUser currentUser(String token) {
                        if (!SESSION.equals(token)) throw new AuthenticationException();
                        return USER;
                    }
                };
        var settings = new AuthSettings(base, false);
        server.createContext(
                PATH,
                new EmailVerificationHandler(
                        service,
                        new SessionGuard(auth, settings),
                        settings,
                        new AuthThrottle(Clock.systemUTC(), false)));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + PATH + path))
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) request.headers(headers);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> confirm(String body) throws Exception {
        return send("/confirm", "POST", body, "Content-Type", "application/json");
    }

    HttpResponse<String> resend(String body) throws Exception {
        return send(
                "/resend",
                "POST",
                body,
                "Cookie",
                "casa_session=" + SESSION,
                "X-CSRF-Token",
                SessionTokens.csrfToken(SESSION));
    }

    @Test
    void linkConfirmsOnceAndBadRequestsGetTheSameAnswer() throws Exception {
        var ok = confirm("{\"token\":\"" + LINK + "\"}");
        assertEquals(200, ok.statusCode());
        assertEquals("{\"confirmed\":true}", ok.body());
        assertEquals("no-store", ok.headers().firstValue("Cache-Control").orElseThrow());
        for (String body : List.of(
                "{\"token\":\"" + LINK + "\"}",
                "{\"token\":\"" + SessionTokens.create() + "\"}",
                "{\"token\":\"curto\"}",
                "{\"token\":\"" + LINK + "\",\"extra\":1}",
                "{\"token\":1}",
                "[]")) {
            var response = confirm(body);
            assertEquals(400, response.statusCode(), body);
            assertTrue(response.body().contains("INVALID_CONFIRMATION_TOKEN"));
        }
        assertEquals(415, send("/confirm", "POST", "{}").statusCode());
        assertEquals(405, send("/confirm", "GET", "").statusCode());
        assertEquals(404, send("/outra", "POST", "").statusCode());
        assertEquals(
                403,
                send(
                                "/confirm",
                                "POST",
                                "{\"token\":\"" + LINK + "\"}",
                                "Content-Type",
                                "application/json",
                                "Origin",
                                "https://outro.example")
                        .statusCode());
    }

    @Test
    void resendNeedsSessionAndCsrfAndMailsAFreshLink() throws Exception {
        assertEquals(401, send("/resend", "POST", "").statusCode());
        assertEquals(
                403,
                send("/resend", "POST", "", "Cookie", "casa_session=" + SESSION).statusCode());
        assertEquals(400, resend("{}").statusCode());
        var response = resend("");
        assertEquals(202, response.statusCode());
        assertEquals("{\"email\":\"nova@exemplo.test\"}", response.body());
        assertEquals(1, sent.size());
        EmailMessage message = sent.getFirst();
        assertEquals("nova@exemplo.test", message.to());
        String link = message.body()
                .lines()
                .filter(line -> line.startsWith("https://loja.example/#confirm-email/"))
                .findFirst()
                .orElseThrow();
        String token = link.substring("https://loja.example/#confirm-email/".length());
        assertEquals(SessionTokens.hash(token), tokens.created.getFirst());

        tokens.next = EmailVerificationRepository.Request.ALREADY_VERIFIED;
        assertEquals(409, resend("").statusCode());
        tokens.next = EmailVerificationRepository.Request.LIMIT_REACHED;
        var limited = resend("");
        assertEquals(429, limited.statusCode());
        assertTrue(limited.body().contains("TOO_MANY_CONFIRMATION_EMAILS"));
        assertEquals(1, sent.size());
    }

    @Test
    void registrationSendsTheFirstLink() {
        service.welcome(USER);
        assertEquals(1, sent.size());
        assertTrue(sent.getFirst().subject().contains("Confirme seu email"));
        assertTrue(sent.getFirst().body().contains("48 horas"));
        tokens.next = EmailVerificationRepository.Request.ALREADY_VERIFIED;
        service.welcome(USER);
        assertEquals(1, sent.size());
    }
}
