package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.InventoryRepository;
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

public class InventoryHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(InventoryHandler.class.getName());
    private static final String PATH = "/api/admin/inventory";
    private final InventoryRepository inventory;
    private final SessionGuard guard;

    public InventoryHandler(InventoryRepository inventory, SessionGuard guard) {
        this.inventory = inventory;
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
                LOGGER.log(Level.SEVERE, "Falha na gestão de estoque. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou atualizar o estoque. Tente novamente.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna na gestão de estoque. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou atualizar o estoque. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        long actor = guard.requireAdmin(exchange, exchange.getRequestMethod().equals("POST"))
                .id();
        String path = exchange.getRequestURI().getPath();
        if (path.equals(PATH)) {
            method(exchange, "GET");
            JsonResponse.send(
                    exchange,
                    200,
                    inventory.list(filter(exchange.getRequestURI().getRawQuery())));
            return;
        }
        if (exchange.getRequestURI().getRawQuery() != null
                && !exchange.getRequestURI().getRawQuery().isEmpty())
            throw new CheckoutException(
                    400, "INVALID_INVENTORY_QUERY", "Detalhes e ajustes não aceitam parâmetros na URL.");
        String[] parts = path.split("/", -1);
        if (parts.length < 5 || !path.startsWith(PATH + "/")) throw notFound();
        boolean adjustment = parts.length == 6 && parts[5].equals("adjustments");
        boolean recovery = parts.length == 8 && parts[5].equals("adjustments") && parts[6].equals("by-key");
        if (!adjustment && !recovery && parts.length != 5) throw notFound();
        long variantId;
        try {
            if (!parts[4].matches("[1-9][0-9]*")) throw new NumberFormatException();
            variantId = Long.parseLong(parts[4]);
        } catch (NumberFormatException exception) {
            throw new CheckoutException(400, "INVALID_VARIANT_ID", "Identificador de variação inválido.");
        }
        method(exchange, adjustment ? "POST" : "GET");
        if (adjustment) {
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1) throw invalidKey();
            UUID key = uuid(keys.getFirst());
            var result = inventory.adjust(actor, variantId, key, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (recovery) JsonResponse.send(exchange, 200, inventory.findByKey(actor, variantId, uuid(parts[7])));
        else JsonResponse.send(exchange, 200, inventory.find(variantId));
    }

    private static InventoryFilter filter(String query) {
        try {
            Map<String, String> fields = new HashMap<>();
            if (query != null && !query.isEmpty())
                for (String part : query.split("&", -1)) {
                    String[] pair = part.split("=", -1);
                    if (pair.length != 2) throw new IllegalArgumentException();
                    String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                            value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                    if (!Set.of("page", "q", "lowStock").contains(name)
                            || value.isEmpty()
                            || fields.putIfAbsent(name, value) != null) throw new IllegalArgumentException();
                }
            String page = fields.getOrDefault("page", "1"), low = fields.getOrDefault("lowStock", "false");
            if (!page.matches("[1-9][0-9]*") || !Set.of("true", "false").contains(low))
                throw new IllegalArgumentException();
            return new InventoryFilter(Integer.parseInt(page), fields.get("q"), low.equals("true"));
        } catch (IllegalArgumentException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_INVENTORY_QUERY",
                    "Informe página positiva, busca válida e lowStock true ou false, sem parâmetros repetidos.");
        }
    }

    private static StockAdjustmentRequest parse(HttpExchange exchange) throws IOException {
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
            Integer delta = null;
            String reason = null;
            Set<String> seen = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!seen.add(name)) throw new IllegalArgumentException();
                    if (name.equals("stockDelta") && reader.peek() == JsonToken.NUMBER) {
                        String raw = reader.nextString();
                        if (!raw.matches("-?(0|[1-9][0-9]*)")) throw new IllegalArgumentException();
                        delta = Integer.valueOf(raw);
                    } else if (name.equals("reason") && reader.peek() == JsonToken.STRING) reason = reader.nextString();
                    else throw new IllegalArgumentException();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || delta == null || reason == null)
                    throw new IllegalArgumentException();
            }
            return new StockAdjustmentRequest(delta, reason);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_STOCK_ADJUSTMENT",
                    "Informe stockDelta inteiro entre -1000000 e 1000000, diferente de zero, e motivo de 1 a 500 caracteres válidos.");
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
            throw invalidKey();
        return UUID.fromString(value);
    }

    private static CheckoutException invalidKey() {
        return new CheckoutException(400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
    }

    private static CheckoutException notFound() {
        return new CheckoutException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
