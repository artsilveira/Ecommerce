package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.Idempotency;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.PathIds;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.SupportRequestRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.*;

public class SupportRequestHandler extends ApiHandler {
    private final SupportRequestRepository requests;
    private final SessionGuard guard;
    private final boolean admin;

    public SupportRequestHandler(SupportRequestRepository requests, SessionGuard guard, boolean admin) {
        super("no atendimento", "Não foi possível concluir a operação de atendimento. Tente novamente.");
        this.requests = requests;
        this.guard = guard;
        this.admin = admin;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String base = admin ? "/api/admin/support-requests" : "/api/support-requests";
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery();
        if (path.equals(base)) {
            if (!admin && exchange.getRequestMethod().equals("POST")) {
                long userId = guard.requireUser(exchange, true).id();
                noQuery(query);
                UUID key = Idempotency.key(exchange);
                var result = requests.create(userId, key, submission(exchange));
                exchange.getResponseHeaders()
                        .set("Location", base + "/" + result.request().id());
                JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                return;
            }
            if (admin) Methods.require(exchange, "GET");
            else Methods.require(exchange, "GET", "POST");
            long userId = user(exchange, false);
            String status;
            int page;
            try {
                Map<String, String> params =
                        QueryParams.parse(query, admin ? Set.of("page", "status") : Set.of("page"));
                status = params.get("status");
                page = QueryParams.page(params);
                if (status != null && !SupportRequestRepository.STATUSES.contains(status))
                    throw new IllegalArgumentException();
            } catch (IllegalArgumentException exception) {
                throw invalidQuery();
            }
            JsonResponse.send(
                    exchange,
                    200,
                    admin ? requests.listForAdmin(status, page) : requests.listForCustomer(userId, page));
            return;
        }
        if (!path.startsWith(base + "/")) throw ApiException.notFound();
        noQuery(query);
        String[] parts = path.substring(base.length() + 1).split("/", -1);
        if (!admin && parts.length == 2 && parts[0].equals("by-key")) {
            Methods.require(exchange, "GET");
            long userId = guard.requireUser(exchange, false).id();
            JsonResponse.send(exchange, 200, requests.findByKey(userId, Idempotency.parse(parts[1])));
            return;
        }
        long id = PathIds.parse(parts[0], "INVALID_SUPPORT_REQUEST_ID", "Identificador de solicitação inválido.");
        if (parts.length == 1) {
            Methods.require(exchange, "GET");
            long userId = user(exchange, false);
            JsonResponse.send(exchange, 200, admin ? requests.findForAdmin(id) : requests.findForCustomer(userId, id));
            return;
        }
        if (!admin) throw ApiException.notFound();
        if (parts.length == 2 && parts[1].equals("review")) {
            Methods.require(exchange, "POST");
            long actor = guard.requireAdmin(exchange, true).id();
            RequestBody.requireEmpty(exchange, "Esta operação não aceita corpo.");
            var result = requests.review(actor, id);
            JsonResponse.send(exchange, 200, result);
            return;
        }
        if (parts.length == 2 && parts[1].equals("decision")) {
            Methods.require(exchange, "POST");
            long actor = guard.requireAdmin(exchange, true).id();
            UUID key = Idempotency.key(exchange);
            var result = requests.decide(actor, id, key, decision(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        if (parts.length == 4 && parts[1].equals("decision") && parts[2].equals("by-key")) {
            Methods.require(exchange, "GET");
            long actor = guard.requireAdmin(exchange, false).id();
            JsonResponse.send(exchange, 200, requests.findDecision(actor, id, Idempotency.parse(parts[3])));
            return;
        }
        throw ApiException.notFound();
    }

    private long user(HttpExchange exchange, boolean mutation) throws SQLException {
        return (admin ? guard.requireAdmin(exchange, mutation) : guard.requireUser(exchange, mutation)).id();
    }

    static SupportRequestSubmission submission(HttpExchange exchange) throws IOException {
        String json = body(exchange);
        try {
            Map<String, Object> fields = read(json, Set.of("orderId", "customOrderId", "requestType", "description"));
            if (!fields.containsKey("requestType") || !fields.containsKey("description"))
                throw new IllegalArgumentException();
            return new SupportRequestSubmission(
                    id(fields.get("orderId")),
                    id(fields.get("customOrderId")),
                    (String) fields.get("requestType"),
                    (String) fields.get("description"));
        } catch (IOException | IllegalArgumentException | IllegalStateException | ClassCastException exception) {
            throw new ApiException(
                    400,
                    "INVALID_SUPPORT_REQUEST",
                    "Informe um pedido ou uma encomenda, o tipo da solicitação e uma descrição de até 2000 caracteres.");
        }
    }

    static SupportDecision decision(HttpExchange exchange) throws IOException {
        String json = body(exchange);
        try {
            Map<String, Object> fields =
                    read(json, Set.of("expectedStatus", "decision", "resolution", "refund", "restock"));
            if (fields.size() != 5) throw new IllegalArgumentException();
            return new SupportDecision(
                    (String) fields.get("expectedStatus"),
                    (String) fields.get("decision"),
                    (String) fields.get("resolution"),
                    (Boolean) fields.get("refund"),
                    (Boolean) fields.get("restock"));
        } catch (IOException
                | IllegalArgumentException
                | IllegalStateException
                | ClassCastException
                | NullPointerException exception) {
            throw new ApiException(
                    400,
                    "INVALID_SUPPORT_DECISION",
                    "Informe a situação esperada, a decisão, a resolução e as opções de reembolso e reposição.");
        }
    }

    private static Long id(Object value) {
        if (value == null) return null;
        String text = (String) value;
        if (!text.matches("[1-9][0-9]{0,17}")) throw new IllegalArgumentException();
        return Long.parseLong(text);
    }

    private static String body(HttpExchange exchange) throws IOException {
        try {
            return RequestBody.json(exchange, 16 * 1024);
        } catch (IOException exception) {
            throw new ApiException(400, "INVALID_REQUEST", "Corpo inválido.");
        }
    }

    private static Map<String, Object> read(String json, Set<String> names) throws IOException {
        Map<String, Object> fields = new HashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!names.contains(name) || fields.containsKey(name)) throw new IllegalArgumentException();
                JsonToken token = reader.peek();
                boolean identifier = name.endsWith("Id"), flag = name.equals("refund") || name.equals("restock");
                if (identifier && token == JsonToken.NUMBER) fields.put(name, reader.nextString());
                else if (identifier && token == JsonToken.NULL) {
                    reader.nextNull();
                    fields.put(name, null);
                } else if (flag && token == JsonToken.BOOLEAN) fields.put(name, reader.nextBoolean());
                else if (!identifier && !flag && token == JsonToken.STRING) fields.put(name, reader.nextString());
                else throw new IllegalArgumentException();
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
        }
        return fields;
    }

    private static void noQuery(String query) {
        if (query != null && !query.isEmpty()) throw invalidQuery();
    }

    private static ApiException invalidQuery() {
        return new ApiException(400, "INVALID_SUPPORT_QUERY", "Parâmetros de consulta inválidos.");
    }
}
