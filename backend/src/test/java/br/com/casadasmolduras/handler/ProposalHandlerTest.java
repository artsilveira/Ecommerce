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
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProposalHandlerTest {
    static final String TOKEN = SessionTokens.create(),
            CUSTOMER = "/api/quotes/9/proposals",
            ADMIN = "/api/admin/quotes/9/proposals";
    static final String BODY =
            "{\"expectedRevision\":0,\"specifications\":\" Moldura preta 30 x 40 cm. \",\"components\":[{\"description\":\" Moldura \",\"amount\":\"35.00\"},{\"description\":\"Montagem\",\"amount\":\"25\"}],\"productionDays\":5}";

    static class Auth extends AuthenticationService {
        String role = "ADMIN";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Operador", "admin@exemplo.test", role);
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Auth auth;
    Repository proposals;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        proposals = new Repository();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var guard = new SessionGuard(auth, new AuthSettings(base, false));
        server.createContext("/api/quotes/", new ProposalHandler(proposals, guard, false));
        server.createContext("/api/admin/quotes/", new ProposalHandler(proposals, guard, true));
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

    @Test
    void customerReadsOwnScopeAndCannotPublish() throws Exception {
        assertEquals(401, send(CUSTOMER, "GET", "", false).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(200, send(CUSTOMER, "GET", "", true).statusCode());
        assertEquals(7, proposals.scope);
        assertEquals(405, send(CUSTOMER, "POST", BODY, true).statusCode());
        assertEquals(403, send(ADMIN, "GET", "", true).statusCode());
        assertEquals(403, send(ADMIN, "POST", BODY, true).statusCode());
        assertEquals(1, proposals.calls);
    }

    @Test
    void adminBindsActorAndServerCalculatesTotal() throws Exception {
        assertEquals(200, send(ADMIN + "?page=2", "GET", "", true).statusCode());
        assertNull(proposals.scope);
        assertEquals(2, proposals.page);
        var result = send(ADMIN, "POST", BODY, true);
        assertEquals(201, result.statusCode());
        assertEquals(7, proposals.actor);
        assertEquals(new BigDecimal("60.00"), proposals.request.productionPrice());
        assertEquals("Moldura", proposals.request.components().getFirst().description());
        assertEquals("Moldura preta 30 x 40 cm.", proposals.request.specifications());
        assertEquals("no-store", result.headers().firstValue("Cache-Control").orElseThrow());
        proposals.replay = true;
        assertEquals(200, send(ADMIN, "POST", BODY, true).statusCode());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "page=0",
                "page=-1",
                "page=1.5",
                "page=2147483648",
                "page=1&page=2",
                "page=1&%70age=2",
                "page=",
                "status=RESPONDED",
                "page=1&"
            })
    void rejectsInvalidOrRepeatedQueries(String query) throws Exception {
        assertEquals(400, send(ADMIN + "?" + query, "GET", "", true).statusCode());
        assertEquals(0, proposals.calls);
    }

    @Test
    void rejectsUnknownFieldsDuplicateFieldsAndInvalidAmounts() throws Exception {
        for (String body : List.of(
                "[]",
                "null",
                "{}",
                BODY + "{}",
                BODY.replace("\"expectedRevision\":0", "\"expectedRevision\":-1"),
                BODY.replace("\"expectedRevision\":0", "\"expectedRevision\":1.0"),
                BODY.replace("\"expectedRevision\":0", "\"expectedRevision\":2147483647"),
                BODY.replace("\"amount\":\"35.00\"", "\"amount\":35"),
                BODY.replace("35.00", "3.500"),
                BODY.replace("35.00", "3e1"),
                BODY.replace("35.00", "-1"),
                BODY.replace("35.00", "10000000000"),
                BODY.replace("35.00", " 35"),
                BODY.replace("\"productionDays\":5", "\"productionDays\":0"),
                BODY.replace("\"productionDays\":5", "\"productionDays\":366"),
                BODY.replace("\"productionDays\":5", "\"productionDays\":\"5\""),
                BODY.replace("\"expectedRevision\":0", "\"expectedRevision\":0,\"expectedRevision\":1"),
                BODY.replace("\"productionDays\":5", "\"productionDays\":5,\"createdBy\":99"),
                BODY.replace("\"productionDays\":5", "\"productionDays\":5,\"productionPrice\":1"),
                BODY.replace(" Moldura preta 30 x 40 cm. ", " "),
                BODY.replace(" Moldura ", " "),
                BODY.replace("\"description\":\" Moldura \"", "\"description\":null"))) {
            assertEquals(400, send(ADMIN, "POST", body, true).statusCode(), body);
        }
        assertEquals(0, proposals.calls);
    }

    @Test
    void preservesBusinessConflictsAndHidesSql() throws Exception {
        proposals.conflict = true;
        assertEquals(409, send(ADMIN, "POST", BODY, true).statusCode());
        proposals.conflict = false;
        proposals.fail = true;
        var result = send(ADMIN, "POST", BODY, true);
        assertEquals(500, result.statusCode());
        assertFalse(result.body().contains("SQL_SECRET"));
    }

    @Test
    void enforcesOriginCsrfAndBodyLimit() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + ADMIN))
                .header("Cookie", "casa_session=" + TOKEN)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(BODY))
                .build();
        assertEquals(
                403, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(
                403,
                send(ADMIN, "GET", "", true, "Origin", "http://foreign.invalid").statusCode());
        assertEquals(413, send(ADMIN, "POST", " ".repeat(32769), true).statusCode());
        assertEquals(400, send(ADMIN + "?page=1", "POST", BODY, true).statusCode());
        assertEquals(404, send(ADMIN + "/extra", "GET", "", true).statusCode());
        assertEquals(400, send("/api/quotes/0/proposals", "GET", "", true).statusCode());
        assertEquals(200, send(ADMIN, "GET", "", true).statusCode());
        auth.role = "CUSTOMER";
        assertEquals(403, send(ADMIN, "GET", "", true).statusCode());
    }

    @Test
    void validatesComponentsAndKeepsExactCents() {
        var input = new ProposalRequest(
                0,
                "Linha 1\r\nLinha 2",
                List.of(
                        new ProposalRequest.Component("Vidro", new BigDecimal("9.60")),
                        new ProposalRequest.Component("Fundo", new BigDecimal("3.60"))),
                5);
        assertEquals(new BigDecimal("13.20"), input.productionPrice());
        assertEquals("Linha 1\nLinha 2", input.specifications());
        assertThrows(IllegalArgumentException.class, () -> new ProposalRequest(0, "Spec", List.of(), 5));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProposalRequest(
                        0, "Spec", List.of(new ProposalRequest.Component("Zero", BigDecimal.ZERO)), 5));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProposalRequest(
                        0, "Spec", Collections.nCopies(21, new ProposalRequest.Component("Item", BigDecimal.ONE)), 5));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProposalRequest(
                        0,
                        "Spec",
                        List.of(
                                new ProposalRequest.Component("A", new BigDecimal("9999999999.99")),
                                new ProposalRequest.Component("B", BigDecimal.ONE)),
                        5));
        assertThrows(IllegalArgumentException.class, () -> new ProposalSettings(0, new BigDecimal("50")));
    }

    static class Repository extends ProposalRepository {
        int calls, page;
        Long scope;
        long actor;
        ProposalRequest request;
        boolean replay, fail, conflict;

        Repository() {
            super(new ProposalSettings(7, new BigDecimal("50.00")));
        }

        QuoteProposal proposal() {
            return new QuoteProposal(
                    11,
                    1,
                    7,
                    "Operador",
                    "Spec",
                    List.of(new ProposalRequest.Component("Montagem", new BigDecimal("25.00"))),
                    null,
                    new BigDecimal("25.00"),
                    5,
                    new BigDecimal("50.00"),
                    "2026-12-15T12:00:00Z",
                    "2026-12-22T12:00:00Z",
                    false);
        }

        @Override
        public Publication publish(long actor, long quoteId, ProposalRequest request) throws SQLException {
            calls++;
            this.actor = actor;
            this.request = request;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            if (conflict) throw new CheckoutException(409, "PROPOSAL_REVISION_CHANGED", "Versão alterada.");
            return new Publication(proposal(), replay);
        }

        @Override
        public ProposalPage list(Long user, long id, int page) {
            calls++;
            scope = user;
            this.page = page;
            return new ProposalPage(
                    id, "RESPONDED", 1, List.of(proposal()), page, 10, false, 7, new BigDecimal("50.00"));
        }
    }
}
