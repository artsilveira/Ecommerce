package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.PaymentAlert;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.PaymentAlertRepository;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentAlertHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final PaymentAlert ALERT = new PaymentAlert(
            4,
            "ORDER_CLOSED",
            "195700000001",
            12L,
            null,
            null,
            new BigDecimal("89.90"),
            "Pagamento aprovado depois do cancelamento.",
            "2026-12-17T10:00:00Z",
            null,
            null,
            null);

    String role = "ADMIN";
    final List<String> calls = new ArrayList<>();
    HttpServer server;
    HttpClient client;
    String base;

    @BeforeEach
    void start() throws Exception {
        var auth =
                new AuthenticationService(
                        new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC()) {
                    @Override
                    public RegisteredUser currentUser(String token) {
                        if (!TOKEN.equals(token)) throw new AuthenticationException();
                        return new RegisteredUser(7, "Operador", "operador@exemplo.test", role);
                    }
                };
        var alerts = new PaymentAlertRepository() {
            @Override
            public List<PaymentAlert> list(boolean resolved) {
                calls.add("list " + resolved);
                return List.of(ALERT);
            }

            @Override
            public PaymentAlert resolve(long actorId, long id, String resolution) {
                calls.add("resolve " + actorId + " " + id + " " + resolution);
                if (id == 5) throw new ApiException(409, "PAYMENT_ALERT_RESOLVED", "Já resolvido.");
                return ALERT;
            }
        };
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/api/admin/payment-alerts",
                new PaymentAlertHandler(alerts, new SessionGuard(auth, new AuthSettings(base, false))));
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, boolean csrf) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("Cookie", "casa_session=" + TOKEN);
        if (csrf) request.header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN));
        return client.send(
                request.method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void adminListsAndResolvesWithCsrf() throws Exception {
        assertEquals(200, send("/api/admin/payment-alerts", "GET", "", false).statusCode());
        assertEquals(
                200,
                send("/api/admin/payment-alerts?status=RESOLVED", "GET", "", false)
                        .statusCode());
        assertEquals(
                400,
                send("/api/admin/payment-alerts?status=ALL", "GET", "", false).statusCode());
        assertEquals(
                400, send("/api/admin/payment-alerts?page=2", "GET", "", false).statusCode());
        var resolved = send(
                "/api/admin/payment-alerts/4/resolve", "POST", "{\"resolution\":\"  Estornado no painel.  \"}", true);
        assertEquals(200, resolved.statusCode());
        assertTrue(resolved.body().contains("\"kind\":\"ORDER_CLOSED\""));
        assertEquals(
                403,
                send("/api/admin/payment-alerts/4/resolve", "POST", "{\"resolution\":\"Feito.\"}", false)
                        .statusCode());
        for (String body : List.of(
                "{}",
                "{\"resolution\":\"\"}",
                "{\"resolution\":\"   \"}",
                "{\"resolution\":\"" + "a".repeat(501) + "\"}",
                "{\"resolution\":\"ok\",\"resolution\":\"ok\"}",
                "{\"resolution\":\"ok\",\"extra\":1}",
                "{\"resolution\":5}"))
            assertEquals(
                    400,
                    send("/api/admin/payment-alerts/4/resolve", "POST", body, true)
                            .statusCode(),
                    body);
        assertEquals(
                409,
                send("/api/admin/payment-alerts/5/resolve", "POST", "{\"resolution\":\"Feito.\"}", true)
                        .statusCode());
        assertEquals(
                405,
                send("/api/admin/payment-alerts/4/resolve", "GET", "", false).statusCode());
        assertEquals(404, send("/api/admin/payment-alerts/4", "GET", "", false).statusCode());
        assertEquals(
                400,
                send("/api/admin/payment-alerts/x/resolve", "POST", "{\"resolution\":\"Feito.\"}", true)
                        .statusCode());
        assertEquals(
                List.of("list false", "list true", "resolve 7 4 Estornado no painel.", "resolve 7 5 Feito."), calls);
    }

    @Test
    void customersCannotSeeAlerts() throws Exception {
        role = "CUSTOMER";
        assertEquals(403, send("/api/admin/payment-alerts", "GET", "", false).statusCode());
        assertEquals(
                403,
                send("/api/admin/payment-alerts/4/resolve", "POST", "{\"resolution\":\"Feito.\"}", true)
                        .statusCode());
        assertTrue(calls.isEmpty());
    }
}
