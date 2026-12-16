package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.CounterSaleRequest;
import br.com.casadasmolduras.repository.CounterSaleRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class CounterSaleHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(CounterSaleHandler.class.getName());
    private static final String BASE = "/api/admin/counter-sales";
    private static final String UUID_PATTERN =
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private static final String INVALID =
            "Informe de 1 a 50 variações sem repetir, quantidades inteiras de 1 a 1000, forma de pagamento CASH, PIX ou CARD, total esperado e, se quiser, nome do cliente (até 150) e observação (até 500).";
    private final CounterSaleRepository sales;
    private final SessionGuard guard;

    public CounterSaleHandler(CounterSaleRepository sales, SessionGuard guard) {
        this.sales = sales;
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
                LOGGER.log(Level.SEVERE, "Falha na venda de balcão. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou registrar a venda. Tente novamente.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna na venda de balcão. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou registrar a venda. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery(),
                method = exchange.getRequestMethod();
        long actor = guard.requireAdmin(exchange, method.equals("POST")).id();
        if (path.equals(BASE)) {
            allow(exchange, "GET, POST", "GET", "POST");
            if (method.equals("GET")) {
                JsonResponse.send(exchange, 200, sales.list(page(query)));
                return;
            }
            noQuery(query);
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1) throw invalidKey();
            UUID key = uuid(keys.getFirst());
            var result = sales.create(actor, key, request(exchange));
            exchange.getResponseHeaders()
                    .set("Location", BASE + "/" + result.sale().id());
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        if (!path.startsWith(BASE + "/")) throw notFound();
        noQuery(query);
        String[] parts = path.substring(BASE.length() + 1).split("/", -1);
        allow(exchange, "GET", "GET");
        if (parts.length == 2 && parts[0].equals("by-key")) {
            JsonResponse.send(exchange, 200, sales.findByKey(actor, uuid(parts[1])));
            return;
        }
        if (parts.length != 1) throw notFound();
        if (!parts[0].matches("[1-9][0-9]{0,17}"))
            throw new CheckoutException(400, "INVALID_COUNTER_SALE_ID", "Identificador de venda inválido.");
        JsonResponse.send(exchange, 200, sales.find(Long.parseLong(parts[0])));
    }

    static CounterSaleRequest request(HttpExchange exchange) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new CheckoutException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(16385);
        if (bytes.length > 16384) throw new CheckoutException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 16 KiB.");
        try {
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            List<CounterSaleRequest.Item> items = null;
            String payment = null, customer = null, notes = null;
            BigDecimal total = null;
            Set<String> seen = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!seen.add(name)) throw new IllegalArgumentException();
                    switch (name) {
                        case "items" -> items = items(reader);
                        case "paymentMethod" -> payment = string(reader, false);
                        case "customerName" -> customer = string(reader, true);
                        case "notes" -> notes = string(reader, true);
                        case "expectedTotal" -> {
                            if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                            String raw = reader.nextString();
                            if (!raw.matches("(0|[1-9][0-9]{0,11})(\\.[0-9]{1,2})?"))
                                throw new IllegalArgumentException();
                            total = new BigDecimal(raw);
                        }
                        default -> throw new IllegalArgumentException();
                    }
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT
                        || !seen.equals(Set.of("items", "paymentMethod", "customerName", "notes", "expectedTotal")))
                    throw new IllegalArgumentException();
            }
            return new CounterSaleRequest(items, payment, customer, notes, total);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new CheckoutException(400, "INVALID_COUNTER_SALE", INVALID);
        }
    }

    private static List<CounterSaleRequest.Item> items(JsonReader reader) throws IOException {
        List<CounterSaleRequest.Item> items = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (items.size() >= CounterSaleRequest.MAX_ITEMS) throw new IllegalArgumentException();
            Long variant = null;
            Integer quantity = null;
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                String raw = reader.nextString();
                if (name.equals("variantId") && variant == null && raw.matches("[1-9][0-9]{0,17}"))
                    variant = Long.parseLong(raw);
                else if (name.equals("quantity") && quantity == null && raw.matches("[1-9][0-9]{0,3}"))
                    quantity = Integer.parseInt(raw);
                else throw new IllegalArgumentException();
            }
            reader.endObject();
            if (variant == null || quantity == null) throw new IllegalArgumentException();
            items.add(new CounterSaleRequest.Item(variant, quantity));
        }
        reader.endArray();
        return items;
    }

    private static String string(JsonReader reader, boolean nullable) throws IOException {
        if (nullable && reader.peek() == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
        return reader.nextString();
    }

    private static int page(String query) {
        try {
            if (query == null || query.isEmpty()) return 1;
            String[] pair = query.split("=", -1);
            if (pair.length != 2
                    || !URLDecoder.decode(pair[0], StandardCharsets.UTF_8).equals("page"))
                throw new IllegalArgumentException();
            String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            if (!value.matches("[1-9][0-9]{0,9}") || Long.parseLong(value) > Integer.MAX_VALUE)
                throw new IllegalArgumentException();
            return Integer.parseInt(value);
        } catch (IllegalArgumentException exception) {
            throw new CheckoutException(400, "INVALID_COUNTER_SALE_QUERY", "Informe apenas page positiva.");
        }
    }

    private static UUID uuid(String value) {
        if (value == null || !value.matches(UUID_PATTERN)) throw invalidKey();
        return UUID.fromString(value);
    }

    private static void allow(HttpExchange exchange, String header, String... methods) {
        if (!Arrays.asList(methods).contains(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", header);
            throw new CheckoutException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }

    private static void noQuery(String query) {
        if (query != null && !query.isEmpty())
            throw new CheckoutException(400, "INVALID_COUNTER_SALE_QUERY", "Esta rota não aceita parâmetros na URL.");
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
