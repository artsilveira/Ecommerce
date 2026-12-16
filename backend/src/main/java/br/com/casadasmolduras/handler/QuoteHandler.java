package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.QuoteRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class QuoteHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(QuoteHandler.class.getName());
    private final QuoteRepository quotes;
    private final SessionGuard guard;
    private final boolean admin;
    private final String root;

    public QuoteHandler(QuoteRepository quotes, SessionGuard guard, boolean admin) {
        this.quotes = quotes;
        this.guard = guard;
        this.admin = admin;
        this.root = admin ? "/api/admin/quotes" : "/api/quotes";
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
                LOGGER.log(Level.SEVERE, "Falha em orçamento. SQLState: {0}", e.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou enviar o orçamento. Tente novamente.");
            } catch (RuntimeException e) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna em orçamento. Tipo: {0}",
                        e.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou enviar o orçamento. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        boolean mutation = exchange.getRequestMethod().equals("POST");
        long actor = (admin ? guard.requireAdmin(exchange, mutation) : guard.requireUser(exchange, mutation)).id();
        String path = exchange.getRequestURI().getPath();
        if (path.equals(root)) {
            if (exchange.getRequestMethod().equals("GET")) {
                JsonResponse.send(
                        exchange,
                        200,
                        admin
                                ? quotes.listForAdmin(
                                        filter(exchange.getRequestURI().getRawQuery()))
                                : quotes.listForCustomer(
                                        actor, filter(exchange.getRequestURI().getRawQuery())));
                return;
            }
            if (admin) {
                method(exchange, "GET");
                return;
            }
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.getResponseHeaders().set("Allow", "GET, POST");
                throw new ApiException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
            }
            noQuery(exchange);
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1) throw invalidKey();
            UUID key = uuid(keys.getFirst());
            var result = quotes.create(actor, key, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        noQuery(exchange);
        method(exchange, "GET");
        if (!path.startsWith(root + "/")) throw notFound();
        String suffix = path.substring(root.length() + 1);
        if (!admin && suffix.startsWith("by-key/") && suffix.split("/", -1).length == 2) {
            JsonResponse.send(exchange, 200, quotes.findByKey(actor, uuid(suffix.substring(7))));
            return;
        }
        if (suffix.contains("/")) throw notFound();
        long id;
        try {
            if (!suffix.matches("[1-9][0-9]*")) throw new NumberFormatException();
            id = Long.parseLong(suffix);
        } catch (NumberFormatException e) {
            throw new ApiException(400, "INVALID_QUOTE_ID", "Identificador de orçamento inválido.");
        }
        JsonResponse.send(exchange, 200, admin ? quotes.findForAdmin(id) : quotes.findForCustomer(actor, id));
    }

    private static QuoteFilter filter(String query) {
        try {
            Map<String, String> fields = new HashMap<>();
            if (query != null && !query.isEmpty())
                for (String part : query.split("&", -1)) {
                    String[] pair = part.split("=", -1);
                    if (pair.length != 2) throw new IllegalArgumentException();
                    String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                            value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                    if (!Set.of("page", "status").contains(name)
                            || value.isEmpty()
                            || fields.putIfAbsent(name, value) != null) throw new IllegalArgumentException();
                }
            String page = fields.getOrDefault("page", "1");
            if (!page.matches("[1-9][0-9]*")) throw new IllegalArgumentException();
            return new QuoteFilter(Integer.parseInt(page), fields.get("status"));
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    400,
                    "INVALID_QUOTE_QUERY",
                    "Informe página positiva e situação válida, sem filtros desconhecidos ou repetidos.");
        }
    }

    private static QuoteRequest parse(HttpExchange exchange) throws IOException {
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
            Map<String, String> strings = new HashMap<>();
            Map<String, BigDecimal> dimensions = new HashMap<>();
            Boolean printing = null;
            Set<String> fields = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!fields.add(name)) throw new IllegalArgumentException();
                    if (Set.of("productType", "measurementReference", "desiredFinish", "notes")
                                    .contains(name)
                            && reader.peek() == JsonToken.STRING) strings.put(name, reader.nextString());
                    else if (Set.of("widthCm", "heightCm").contains(name) && reader.peek() == JsonToken.NUMBER) {
                        String raw = reader.nextString();
                        if (!raw.matches("(0|[1-9][0-9]{0,5})(\\.[0-9]{1,2})?")) throw new IllegalArgumentException();
                        dimensions.put(name, new BigDecimal(raw));
                    } else if (name.equals("requiresPrinting") && reader.peek() == JsonToken.BOOLEAN)
                        printing = reader.nextBoolean();
                    else throw new IllegalArgumentException();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 7 || printing == null)
                    throw new IllegalArgumentException();
            }
            return new QuoteRequest(
                    strings.get("productType"),
                    dimensions.get("widthCm"),
                    dimensions.get("heightCm"),
                    strings.get("measurementReference"),
                    strings.get("desiredFinish"),
                    printing,
                    strings.get("notes"));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_QUOTE_REQUEST",
                    "Informe tipo de peça, medidas positivas com até duas casas decimais, referência, acabamento, impressão e observações válidas.");
        }
    }

    private static void noQuery(HttpExchange exchange) {
        if (exchange.getRequestURI().getRawQuery() != null
                && !exchange.getRequestURI().getRawQuery().isEmpty())
            throw new ApiException(400, "INVALID_QUOTE_QUERY", "Esta operação não aceita parâmetros na URL.");
    }

    private static void method(HttpExchange exchange, String method) {
        if (!exchange.getRequestMethod().equals(method)) {
            exchange.getResponseHeaders().set("Allow", method);
            throw new ApiException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }

    private static UUID uuid(String value) {
        if (value == null
                || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw invalidKey();
        return UUID.fromString(value);
    }

    private static ApiException invalidKey() {
        return new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
    }

    private static ApiException notFound() {
        return new ApiException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
