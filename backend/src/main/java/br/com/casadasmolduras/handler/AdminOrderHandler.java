package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.AdminOrderRepository;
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

public class AdminOrderHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(AdminOrderHandler.class.getName());
    private final AdminOrderRepository orders;
    private final SessionGuard guard;

    public AdminOrderHandler(AdminOrderRepository orders, SessionGuard guard) {
        this.orders = orders;
        this.guard = guard;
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
            } catch (CheckoutException exception) {
                error(exchange, exception.status(), exception.code(), exception.getMessage());
            } catch (SQLException exception) {
                LOGGER.log(Level.SEVERE, "Falha na administração de pedidos. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação administrativa. Tente novamente.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna na administração de pedidos. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação administrativa. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        long actorId = guard.requireAdmin(exchange, exchange.getRequestMethod().equals("POST"))
                .id();
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/api/admin/orders")) {
            method(exchange, "GET");
            JsonResponse.send(
                    exchange, 200, orders.list(filter(exchange.getRequestURI().getRawQuery())));
            return;
        }
        if (exchange.getRequestURI().getRawQuery() != null
                && !exchange.getRequestURI().getRawQuery().isEmpty())
            throw new CheckoutException(
                    400, "INVALID_ADMIN_QUERY", "Detalhes e atualizações não aceitam parâmetros na URL.");
        String[] parts = path.split("/", -1);
        if (parts.length < 5 || !parts[1].equals("api") || !parts[2].equals("admin") || !parts[3].equals("orders"))
            throw notFound();
        boolean transition = parts.length == 6 && parts[5].equals("transitions");
        boolean cancellation = parts.length == 6 && parts[5].equals("cancellation");
        boolean byKey = parts.length == 8 && parts[5].equals("transitions") && parts[6].equals("by-key");
        if (!transition && !cancellation && !byKey && parts.length != 5) throw notFound();
        long id;
        try {
            if (!parts[4].matches("[1-9][0-9]*")) throw new NumberFormatException();
            id = Long.parseLong(parts[4]);
        } catch (NumberFormatException exception) {
            throw new CheckoutException(400, "INVALID_ORDER_ID", "Identificador de pedido inválido.");
        }
        method(exchange, transition || cancellation ? "POST" : "GET");
        if (cancellation) {
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1)
                throw new CheckoutException(
                        400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
            UUID key = uuid(keys.getFirst());
            Map<String, String> fields = fields(
                    exchange,
                    Set.of("expectedStatus", "reason"),
                    "INVALID_ORDER_CANCELLATION",
                    "Informe expectedStatus e motivo de 1 a 500 caracteres válidos.");
            OrderCancellationRequest request;
            try {
                request = new OrderCancellationRequest(fields.get("expectedStatus"), fields.get("reason"));
            } catch (IllegalArgumentException exception) {
                throw new CheckoutException(
                        400,
                        "INVALID_ORDER_CANCELLATION",
                        "Informe expectedStatus e motivo de 1 a 500 caracteres válidos.");
            }
            var result = orders.cancel(actorId, id, key, request);
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (transition) {
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1)
                throw new CheckoutException(
                        400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
            UUID key = uuid(keys.getFirst());
            var result = orders.transition(actorId, id, key, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (byKey) JsonResponse.send(exchange, 200, orders.findByKey(actorId, id, uuid(parts[7])));
        else JsonResponse.send(exchange, 200, orders.find(id));
    }

    private static AdminOrderFilter filter(String query) {
        try {
            Map<String, String> fields = new HashMap<>();
            if (query != null && !query.isEmpty())
                for (String part : query.split("&", -1)) {
                    String[] pair = part.split("=", -1);
                    if (pair.length != 2) throw new IllegalArgumentException();
                    String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                            value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                    if (!Set.of("page", "status", "fulfillmentMethod").contains(name)
                            || value.isEmpty()
                            || fields.putIfAbsent(name, value) != null) throw new IllegalArgumentException();
                }
            String rawPage = fields.getOrDefault("page", "1");
            if (!rawPage.matches("[1-9][0-9]*")) throw new IllegalArgumentException();
            return new AdminOrderFilter(
                    Integer.parseInt(rawPage), fields.get("status"), fields.get("fulfillmentMethod"));
        } catch (IllegalArgumentException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_ADMIN_QUERY",
                    "Informe página positiva, status e modalidade válidos, sem parâmetros repetidos ou desconhecidos.");
        }
    }

    private static OrderTransitionRequest parse(HttpExchange exchange) throws IOException {
        Map<String, String> fields = fields(
                exchange,
                Set.of("expectedStatus", "newStatus", "reason"),
                "INVALID_ORDER_TRANSITION",
                "Informe expectedStatus, newStatus e motivo de 1 a 500 caracteres válidos.");
        try {
            return new OrderTransitionRequest(
                    fields.get("expectedStatus"), fields.get("newStatus"), fields.get("reason"));
        } catch (IllegalArgumentException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_ORDER_TRANSITION",
                    "Informe expectedStatus, newStatus e motivo de 1 a 500 caracteres válidos.");
        }
    }

    private static Map<String, String> fields(HttpExchange exchange, Set<String> names, String code, String message)
            throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new CheckoutException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(8193);
        if (bytes.length > 8192) throw new CheckoutException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 8 KiB.");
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
                    if (!names.contains(name) || fields.containsKey(name) || reader.peek() != JsonToken.STRING)
                        throw new IllegalArgumentException();
                    fields.put(name, reader.nextString());
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != names.size())
                    throw new IllegalArgumentException();
            }
            return fields;
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new CheckoutException(400, code, message);
        }
    }

    private static void method(HttpExchange exchange, String expected) {
        if (!exchange.getRequestMethod().equals(expected)) {
            exchange.getResponseHeaders().set("Allow", expected);
            throw new CheckoutException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }

    private static UUID uuid(String value) {
        if (value == null
                || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new CheckoutException(400, "INVALID_IDEMPOTENCY_KEY", "Chave UUID inválida.");
        return UUID.fromString(value);
    }

    private static CheckoutException notFound() {
        return new CheckoutException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
