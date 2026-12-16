package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.SupportRequestRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.StringReader;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class SupportRequestHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(SupportRequestHandler.class.getName());
    private static final String UUID_PATTERN =
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private final SupportRequestRepository requests;
    private final SessionGuard guard;
    private final boolean admin;

    public SupportRequestHandler(SupportRequestRepository requests, SessionGuard guard, boolean admin) {
        this.requests = requests;
        this.guard = guard;
        this.admin = admin;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            try {
                dispatch(exchange);
            } catch (AuthenticationException exception) {
                error(exchange, 401, "UNAUTHORIZED", "Entre na sua conta para continuar.");
            } catch (ForbiddenRequestException exception) {
                error(exchange, 403, "FORBIDDEN", "Origem ou token CSRF inválido. Atualize sua sessão.");
            } catch (ApiException exception) {
                error(exchange, exception.status(), exception.code(), exception.getMessage());
            } catch (SQLException exception) {
                LOGGER.log(Level.SEVERE, "Falha no atendimento. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação de atendimento. Tente novamente.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna no atendimento. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação de atendimento. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        String base = admin ? "/api/admin/support-requests" : "/api/support-requests";
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery();
        if (path.equals(base)) {
            if (!admin && exchange.getRequestMethod().equals("POST")) {
                long userId = guard.requireUser(exchange, true).id();
                noQuery(query);
                UUID key = key(exchange);
                var result = requests.create(userId, key, submission(exchange));
                exchange.getResponseHeaders()
                        .set("Location", base + "/" + result.request().id());
                JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                return;
            }
            allow(exchange, admin ? "GET" : "GET, POST", "GET");
            long userId = user(exchange, false);
            Map<String, String> params = params(query, admin ? Set.of("page", "status") : Set.of("page"));
            String page = params.getOrDefault("page", "1"), status = params.get("status");
            if (!page.matches("[1-9][0-9]{0,9}")
                    || Long.parseLong(page) > Integer.MAX_VALUE
                    || (status != null && !SupportRequestRepository.STATUSES.contains(status))) throw invalidQuery();
            JsonResponse.send(
                    exchange,
                    200,
                    admin
                            ? requests.listForAdmin(status, Integer.parseInt(page))
                            : requests.listForCustomer(userId, Integer.parseInt(page)));
            return;
        }
        if (!path.startsWith(base + "/")) throw notFound();
        noQuery(query);
        String[] parts = path.substring(base.length() + 1).split("/", -1);
        if (!admin && parts.length == 2 && parts[0].equals("by-key")) {
            allow(exchange, "GET", "GET");
            long userId = guard.requireUser(exchange, false).id();
            JsonResponse.send(exchange, 200, requests.findByKey(userId, uuid(parts[1])));
            return;
        }
        long id;
        try {
            if (!parts[0].matches("[1-9][0-9]*")) throw new NumberFormatException();
            id = Long.parseLong(parts[0]);
        } catch (NumberFormatException exception) {
            throw new ApiException(400, "INVALID_SUPPORT_REQUEST_ID", "Identificador de solicitação inválido.");
        }
        if (parts.length == 1) {
            allow(exchange, "GET", "GET");
            long userId = user(exchange, false);
            JsonResponse.send(exchange, 200, admin ? requests.findForAdmin(id) : requests.findForCustomer(userId, id));
            return;
        }
        if (!admin) throw notFound();
        if (parts.length == 2 && parts[1].equals("review")) {
            allow(exchange, "POST", "POST");
            long actor = guard.requireAdmin(exchange, true).id();
            if (exchange.getRequestBody().readNBytes(1).length != 0)
                throw new ApiException(400, "INVALID_REQUEST", "Esta operação não aceita corpo.");
            var result = requests.review(actor, id);
            JsonResponse.send(exchange, 200, result);
            return;
        }
        if (parts.length == 2 && parts[1].equals("decision")) {
            allow(exchange, "POST", "POST");
            long actor = guard.requireAdmin(exchange, true).id();
            UUID key = key(exchange);
            var result = requests.decide(actor, id, key, decision(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        if (parts.length == 4 && parts[1].equals("decision") && parts[2].equals("by-key")) {
            allow(exchange, "GET", "GET");
            long actor = guard.requireAdmin(exchange, false).id();
            JsonResponse.send(exchange, 200, requests.findDecision(actor, id, uuid(parts[3])));
            return;
        }
        throw notFound();
    }

    private long user(HttpExchange exchange, boolean mutation) throws SQLException {
        return (admin ? guard.requireAdmin(exchange, mutation) : guard.requireUser(exchange, mutation)).id();
    }

    private static void allow(HttpExchange exchange, String header, String expected) {
        if (!exchange.getRequestMethod().equals(expected)) {
            exchange.getResponseHeaders().set("Allow", header);
            throw new ApiException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }

    private static UUID key(HttpExchange exchange) {
        List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
        if (keys.size() != 1)
            throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
        return uuid(keys.getFirst());
    }

    private static UUID uuid(String value) {
        if (value == null || !value.matches(UUID_PATTERN))
            throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Chave UUID inválida.");
        return UUID.fromString(value);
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
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(16385);
        if (bytes.length > 16384) throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 16 KiB.");
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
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

    private static Map<String, String> params(String query, Set<String> allowed) {
        Map<String, String> values = new HashMap<>();
        if (query == null || query.isEmpty()) return values;
        try {
            for (String part : query.split("&", -1)) {
                String[] pair = part.split("=", -1);
                if (pair.length != 2) throw new IllegalArgumentException();
                String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                if (!allowed.contains(name) || value.isEmpty() || values.put(name, value) != null)
                    throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException exception) {
            throw invalidQuery();
        }
        return values;
    }

    private static ApiException invalidQuery() {
        return new ApiException(400, "INVALID_SUPPORT_QUERY", "Parâmetros de consulta inválidos.");
    }

    private static ApiException notFound() {
        return new ApiException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
