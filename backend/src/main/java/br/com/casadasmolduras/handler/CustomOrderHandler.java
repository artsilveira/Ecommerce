package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.CustomOrderPaymentRepository;
import br.com.casadasmolduras.repository.CustomOrderRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class CustomOrderHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(CustomOrderHandler.class.getName());
    private static final String UUID_PATTERN =
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private final CustomOrderRepository orders;
    private final CustomOrderPaymentRepository payments;
    private final SessionGuard guard;
    private final boolean admin;

    public CustomOrderHandler(
            CustomOrderRepository orders, CustomOrderPaymentRepository payments, SessionGuard guard, boolean admin) {
        this.orders = orders;
        this.payments = payments;
        this.guard = guard;
        this.admin = admin;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            try {
                dispatch(exchange);
            } catch (AuthenticationException e) {
                error(exchange, 401, "UNAUTHORIZED", "Entre na sua conta para continuar.");
            } catch (ForbiddenRequestException e) {
                error(exchange, 403, "FORBIDDEN", "Origem ou token CSRF inválido. Atualize sua sessão.");
            } catch (ApiException e) {
                error(exchange, e.status(), e.code(), e.getMessage());
            } catch (SQLException e) {
                LOGGER.log(Level.SEVERE, "Falha em encomenda. SQLState: {0}", e.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação da encomenda. Tente novamente.");
            } catch (RuntimeException e) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna em encomenda. Tipo: {0}",
                        e.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação da encomenda. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery(),
                method = exchange.getRequestMethod();
        String quotes = admin ? "/api/admin/quotes/" : "/api/quotes/",
                list = admin ? "/api/admin/custom-orders" : "/api/custom-orders";
        if (path.startsWith(quotes)) {
            String[] parts = path.substring(quotes.length()).split("/", -1);
            long quoteId = id(parts[0], "INVALID_QUOTE_ID", "Identificador de orçamento inválido.");
            noQuery(query);
            if (parts.length == 2 && parts[1].equals("custom-order")) {
                allow(exchange, "GET");
                JsonResponse.send(
                        exchange,
                        200,
                        admin
                                ? orders.findByQuoteForAdmin(quoteId)
                                : orders.findByQuoteForCustomer(user(exchange, false), quoteId));
                return;
            }
            if (!admin && parts.length == 2 && parts[1].equals("approval")) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
                if (keys.size() != 1 || !keys.getFirst().matches(UUID_PATTERN))
                    throw new ApiException(
                            400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
                Parsed body = parse(exchange, true);
                var result = orders.approve(
                        userId, quoteId, body.request(), body.reviewHash(), UUID.fromString(keys.getFirst()));
                exchange.getResponseHeaders()
                        .set("Location", "/api/custom-orders/" + result.order().id());
                JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                return;
            }
            if (!admin && parts.length == 3 && parts[1].equals("approval") && parts[2].equals("review")) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                JsonResponse.send(
                        exchange,
                        200,
                        orders.review(userId, quoteId, parse(exchange, false).request()));
                return;
            }
            throw notFound();
        }
        if (path.equals(list)) {
            allow(exchange, "GET");
            Map<String, String> params = params(query, admin ? Set.of("page", "status") : Set.of("page"));
            String page = params.getOrDefault("page", "1"), status = params.get("status");
            if (!page.matches("[1-9][0-9]{0,9}")
                    || Long.parseLong(page) > Integer.MAX_VALUE
                    || (status != null && !CustomOrderRepository.STATUSES.contains(status))) throw invalidQuery();
            JsonResponse.send(
                    exchange,
                    200,
                    admin
                            ? orders.listForAdmin(status, Integer.parseInt(page))
                            : orders.listForCustomer(user(exchange, false), Integer.parseInt(page)));
            return;
        }
        if (path.startsWith(list + "/")) {
            String rest = path.substring(list.length() + 1);
            noQuery(query);
            if (!admin && rest.startsWith("by-key/")) {
                allow(exchange, "GET");
                long userId = user(exchange, false);
                String key = rest.substring("by-key/".length());
                if (!key.matches(UUID_PATTERN))
                    throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Chave UUID inválida.");
                JsonResponse.send(exchange, 200, orders.findByKey(userId, UUID.fromString(key)));
                return;
            }
            String[] parts = rest.split("/", -1);
            long id = id(parts[0], "INVALID_CUSTOM_ORDER_ID", "Identificador de encomenda inválido.");
            if (parts.length == 1) {
                allow(exchange, "GET");
                JsonResponse.send(
                        exchange,
                        200,
                        admin ? orders.findForAdmin(id) : orders.findForCustomer(user(exchange, false), id));
                return;
            }
            if (!admin && parts.length == 2 && parts[1].equals("cancel")) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                if (exchange.getRequestBody().readNBytes(1).length != 0)
                    throw new ApiException(400, "INVALID_REQUEST", "Cancelamento não aceita corpo.");
                JsonResponse.send(exchange, 200, orders.cancel(userId, id));
                return;
            }
            String section = admin ? "transitions" : "payments";
            if (!parts[1].equals(section)) throw notFound();
            if (parts.length == 2 && !admin) {
                allow(exchange, "GET");
                JsonResponse.send(exchange, 200, payments.list(user(exchange, false), id));
                return;
            }
            if ((!admin && parts.length == 3 && parts[2].equals("simulate")) || (admin && parts.length == 2)) {
                allow(exchange, "POST");
                long actor = user(exchange, true);
                UUID key = key(exchange);
                if (admin) {
                    var result = orders.transition(actor, id, key, transition(exchange));
                    JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                } else {
                    var result = payments.simulate(actor, id, key, PaymentHandler.parse(exchange));
                    JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                }
                return;
            }
            if (parts.length == 4 && parts[2].equals("by-key")) {
                allow(exchange, "GET");
                long actor = user(exchange, false);
                if (!parts[3].matches(UUID_PATTERN))
                    throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Chave UUID inválida.");
                UUID key = UUID.fromString(parts[3]);
                JsonResponse.send(
                        exchange,
                        200,
                        admin ? orders.findTransition(actor, id, key) : payments.findByKey(actor, id, key));
                return;
            }
            throw notFound();
        }
        throw notFound();
    }

    private long user(HttpExchange exchange, boolean mutation) throws SQLException {
        return (admin ? guard.requireAdmin(exchange, mutation) : guard.requireUser(exchange, mutation)).id();
    }

    private void allow(HttpExchange exchange, String method) throws SQLException {
        if (!exchange.getRequestMethod().equals(method)) {
            exchange.getResponseHeaders().set("Allow", method);
            throw new ApiException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
        if (admin) user(exchange, false);
    }

    private static UUID key(HttpExchange exchange) {
        List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
        if (keys.size() != 1 || !keys.getFirst().matches(UUID_PATTERN))
            throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
        return UUID.fromString(keys.getFirst());
    }

    private static CustomOrderTransitionRequest transition(HttpExchange exchange) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(8193);
        if (bytes.length > 8192) throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 8 KiB.");
        try {
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            Map<String, String> fields = new HashMap<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!Set.of("expectedStatus", "newStatus", "reason").contains(name)
                            || fields.containsKey(name)
                            || reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                    fields.put(name, reader.nextString());
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 3) throw new IllegalArgumentException();
            }
            return new CustomOrderTransitionRequest(
                    fields.get("expectedStatus"), fields.get("newStatus"), fields.get("reason"));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_CUSTOM_ORDER_TRANSITION",
                    "Informe situação esperada, nova situação e motivo de 1 a 500 caracteres.");
        }
    }

    private static long id(String value, String code, String message) {
        try {
            if (!value.matches("[1-9][0-9]*")) throw new NumberFormatException();
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new ApiException(400, code, message);
        }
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
                if (!allowed.contains(name) || values.put(name, value) != null) throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw invalidQuery();
        }
        return values;
    }

    public record Parsed(ApprovalRequest request, String reviewHash) {}

    static Parsed parse(HttpExchange exchange, boolean approval) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(16385);
        if (bytes.length > 16384) throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 16 KiB.");
        try {
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return parse(json, approval);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_APPROVAL",
                    "Informe a versão da proposta, o destinatário e uma modalidade válida. Entrega exige endereço e zona atendida.");
        }
    }

    static Parsed parse(String json, boolean approval) throws IOException {
        Map<String, String> strings = new HashMap<>();
        Set<String> fields = new HashSet<>();
        Integer revision = null;
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!fields.add(name)) throw new IllegalArgumentException();
                if (name.equals("revisionNumber")) {
                    if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                    String value = reader.nextString();
                    if (!value.matches("[1-9][0-9]{0,9}") || Long.parseLong(value) > Integer.MAX_VALUE)
                        throw new IllegalArgumentException();
                    revision = Integer.parseInt(value);
                } else if (Set.of("fulfillmentMethod", "recipientName", "deliveryZone", "deliveryAddress")
                                .contains(name)
                        || (approval && name.equals("reviewHash"))) {
                    if (reader.peek() == JsonToken.NULL
                            && (name.equals("deliveryZone") || name.equals("deliveryAddress"))) {
                        reader.nextNull();
                        strings.put(name, null);
                    } else {
                        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                        strings.put(name, reader.nextString());
                    }
                } else throw new IllegalArgumentException();
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
        }
        String hash = strings.get("reviewHash");
        if (revision == null || (approval && (hash == null || !hash.matches("[0-9a-f]{64}"))))
            throw new IllegalArgumentException();
        return new Parsed(
                new ApprovalRequest(
                        revision,
                        strings.get("fulfillmentMethod"),
                        strings.get("recipientName"),
                        strings.get("deliveryZone"),
                        strings.get("deliveryAddress")),
                hash);
    }

    private static ApiException invalidQuery() {
        return new ApiException(400, "INVALID_CUSTOM_ORDER_QUERY", "Parâmetros de consulta inválidos.");
    }

    private static ApiException notFound() {
        return new ApiException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
