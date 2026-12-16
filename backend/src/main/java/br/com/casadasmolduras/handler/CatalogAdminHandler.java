package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.AdminCatalog.Filter;
import br.com.casadasmolduras.model.CatalogForms.*;
import br.com.casadasmolduras.repository.CatalogAdminRepository;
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

public class CatalogAdminHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(CatalogAdminHandler.class.getName());
    private static final String BASE = "/api/admin/catalog";
    private static final Set<String> NUMBERS = Set.of("categoryId", "widthCm", "heightCm", "price", "initialStock");
    private static final Set<String> FLAGS = Set.of("active", "featured");
    private final CatalogAdminRepository catalog;
    private final SessionGuard guard;

    public CatalogAdminHandler(CatalogAdminRepository catalog, SessionGuard guard) {
        this.catalog = catalog;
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
                LOGGER.log(Level.SEVERE, "Falha na gestão do catálogo. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou atualizar o catálogo. Tente novamente.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna na gestão do catálogo. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou atualizar o catálogo. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery(),
                method = exchange.getRequestMethod();
        if (!path.startsWith(BASE + "/")) throw notFound();
        String[] parts = path.substring(BASE.length() + 1).split("/", -1);
        long actor = guard.requireAdmin(exchange, !method.equals("GET")).id();
        if (!parts[0].equals("products") || parts.length != 1) noQuery(query);
        switch (parts[0]) {
            case "categories" -> {
                if (parts.length == 1) {
                    allow(exchange, "GET, POST", "GET", "POST");
                    if (method.equals("GET")) JsonResponse.send(exchange, 200, Map.of("items", catalog.categories()));
                    else {
                        var created = catalog.createCategory(category(exchange));
                        location(exchange, "categories/" + created.id());
                        JsonResponse.send(exchange, 201, created);
                    }
                } else if (parts.length == 2) {
                    long id = id(parts[1], "INVALID_CATEGORY_ID");
                    allow(exchange, "PUT", "PUT");
                    JsonResponse.send(exchange, 200, catalog.updateCategory(id, category(exchange)));
                } else throw notFound();
            }
            case "products" -> {
                if (parts.length == 1) {
                    allow(exchange, "GET, POST", "GET", "POST");
                    if (method.equals("GET")) JsonResponse.send(exchange, 200, catalog.products(filter(query)));
                    else {
                        noQuery(query);
                        var created = catalog.createProduct(product(exchange, false));
                        location(exchange, "products/" + created.id());
                        JsonResponse.send(exchange, 201, created);
                    }
                    return;
                }
                long id = id(parts[1], "INVALID_PRODUCT_ID");
                if (parts.length == 2) {
                    allow(exchange, "GET, PUT", "GET", "PUT");
                    JsonResponse.send(
                            exchange,
                            200,
                            method.equals("GET")
                                    ? catalog.product(id)
                                    : catalog.updateProduct(id, product(exchange, true)));
                } else if (parts.length == 3 && parts[2].equals("variants")) {
                    allow(exchange, "POST", "POST");
                    UUID key = key(exchange);
                    var result = catalog.createVariant(actor, id, key, newVariant(exchange));
                    JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                } else if (parts.length == 3 && parts[2].equals("images")) {
                    allow(exchange, "POST", "POST");
                    JsonResponse.send(exchange, 201, catalog.addImage(id, image(exchange)));
                } else throw notFound();
            }
            case "variants" -> {
                if (parts.length != 2) throw notFound();
                long id = id(parts[1], "INVALID_VARIANT_ID");
                allow(exchange, "PUT", "PUT");
                JsonResponse.send(exchange, 200, catalog.updateVariant(id, variant(exchange)));
            }
            case "images" -> {
                long id = parts.length >= 2 ? id(parts[1], "INVALID_IMAGE_ID") : 0;
                if (parts.length == 2) {
                    allow(exchange, "DELETE", "DELETE");
                    noBody(exchange);
                    JsonResponse.send(exchange, 200, catalog.deleteImage(id));
                } else if (parts.length == 3 && (parts[2].equals("move-up") || parts[2].equals("move-down"))) {
                    allow(exchange, "POST", "POST");
                    noBody(exchange);
                    JsonResponse.send(exchange, 200, catalog.moveImage(id, parts[2].equals("move-up")));
                } else throw notFound();
            }
            default -> throw notFound();
        }
    }

    private static CategoryForm category(HttpExchange exchange) throws IOException {
        Map<String, Object> fields = fields(
                exchange,
                Set.of("name", "slug", "active"),
                "INVALID_CATEGORY",
                "Informe nome de até 100 caracteres, endereço com letras minúsculas, números e hífens e a situação da categoria.");
        try {
            return new CategoryForm(
                    (String) fields.get("name"), (String) fields.get("slug"), (Boolean) fields.get("active"));
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid(
                    "INVALID_CATEGORY",
                    "Informe nome de até 100 caracteres, endereço com letras minúsculas, números e hífens e a situação da categoria.");
        }
    }

    private static ProductForm product(HttpExchange exchange, boolean update) throws IOException {
        String message =
                "Informe categoria, nome de até 160 caracteres, endereço com letras minúsculas, números e hífens, descrição de até 5000 caracteres, material de até 120 caracteres e destaque.";
        Set<String> names = update
                ? Set.of("categoryId", "name", "slug", "description", "material", "featured", "active")
                : Set.of("categoryId", "name", "slug", "description", "material", "featured");
        Map<String, Object> fields = fields(exchange, names, "INVALID_PRODUCT", message);
        try {
            return new ProductForm(
                    longValue(fields.get("categoryId")),
                    (String) fields.get("name"),
                    (String) fields.get("slug"),
                    (String) fields.get("description"),
                    (String) fields.get("material"),
                    (Boolean) fields.get("featured"),
                    update ? (Boolean) fields.get("active") : false);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid("INVALID_PRODUCT", message);
        }
    }

    private static final String VARIANT_MESSAGE =
            "Informe largura e altura positivas em centímetros, referência INTERNAL ou EXTERNAL, acabamento de até 120 caracteres, preço positivo com até duas casas e a situação.";

    private static NewVariant newVariant(HttpExchange exchange) throws IOException {
        String message =
                "Informe SKU com letras maiúsculas, números e hífens, estoque inicial de 0 a 1000000 e os dados da variação. "
                        + VARIANT_MESSAGE;
        Map<String, Object> fields = fields(
                exchange,
                Set.of(
                        "sku",
                        "initialStock",
                        "widthCm",
                        "heightCm",
                        "measurementReference",
                        "finish",
                        "price",
                        "active"),
                "INVALID_VARIANT",
                message);
        try {
            String stock = (String) fields.get("initialStock");
            if (stock == null || !stock.matches("0|[1-9][0-9]{0,6}")) throw new IllegalArgumentException();
            return new NewVariant((String) fields.get("sku"), Integer.parseInt(stock), variantForm(fields));
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid("INVALID_VARIANT", message);
        }
    }

    private static VariantForm variant(HttpExchange exchange) throws IOException {
        Map<String, Object> fields = fields(
                exchange,
                Set.of("widthCm", "heightCm", "measurementReference", "finish", "price", "active"),
                "INVALID_VARIANT",
                VARIANT_MESSAGE);
        try {
            return variantForm(fields);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid("INVALID_VARIANT", VARIANT_MESSAGE);
        }
    }

    private static VariantForm variantForm(Map<String, Object> fields) {
        return new VariantForm(
                decimal(fields.get("widthCm")),
                decimal(fields.get("heightCm")),
                (String) fields.get("measurementReference"),
                (String) fields.get("finish"),
                decimal(fields.get("price")),
                (Boolean) fields.get("active"));
    }

    private static ImageForm image(HttpExchange exchange) throws IOException {
        String message =
                "Informe o endereço da imagem (https:// ou caminho iniciado por /) e um texto alternativo de até 250 caracteres.";
        Map<String, Object> fields = fields(exchange, Set.of("imageUrl", "altText"), "INVALID_IMAGE", message);
        try {
            return new ImageForm((String) fields.get("imageUrl"), (String) fields.get("altText"));
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid("INVALID_IMAGE", message);
        }
    }

    private static long longValue(Object value) {
        String text = (String) value;
        if (text == null || !text.matches("[1-9][0-9]{0,17}")) throw new IllegalArgumentException();
        return Long.parseLong(text);
    }

    private static BigDecimal decimal(Object value) {
        String text = (String) value;
        if (text == null || !text.matches("(0|[1-9][0-9]{0,11})(\\.[0-9]{1,2})?")) throw new IllegalArgumentException();
        return new BigDecimal(text);
    }

    private static Map<String, Object> fields(HttpExchange exchange, Set<String> names, String code, String message)
            throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new CheckoutException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(32769);
        if (bytes.length > 32768) throw new CheckoutException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 32 KiB.");
        Map<String, Object> fields = new HashMap<>();
        try {
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!names.contains(name) || fields.containsKey(name)) throw new IllegalArgumentException();
                    JsonToken token = reader.peek();
                    if (NUMBERS.contains(name) && token == JsonToken.NUMBER) fields.put(name, reader.nextString());
                    else if (FLAGS.contains(name) && token == JsonToken.BOOLEAN) fields.put(name, reader.nextBoolean());
                    else if (!NUMBERS.contains(name) && !FLAGS.contains(name) && token == JsonToken.STRING)
                        fields.put(name, reader.nextString());
                    else throw new IllegalArgumentException();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || !fields.keySet().equals(names))
                    throw new IllegalArgumentException();
            }
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw invalid(code, message);
        }
        return fields;
    }

    private static void noBody(HttpExchange exchange) throws IOException {
        if (exchange.getRequestBody().readNBytes(1).length != 0)
            throw new CheckoutException(400, "INVALID_REQUEST", "Esta operação não aceita corpo.");
    }

    private static Filter filter(String query) {
        Map<String, String> values = new HashMap<>();
        try {
            if (query != null && !query.isEmpty())
                for (String part : query.split("&", -1)) {
                    String[] pair = part.split("=", -1);
                    if (pair.length != 2) throw new IllegalArgumentException();
                    String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                            value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                    if (!Set.of("page", "q", "categoryId", "status").contains(name)
                            || value.isEmpty()
                            || values.put(name, value) != null) throw new IllegalArgumentException();
                }
            String page = values.getOrDefault("page", "1"),
                    category = values.get("categoryId"),
                    status = values.get("status"),
                    q = values.get("q");
            if (!page.matches("[1-9][0-9]{0,9}") || Long.parseLong(page) > Integer.MAX_VALUE)
                throw new IllegalArgumentException();
            if (category != null && !category.matches("[1-9][0-9]{0,17}")) throw new IllegalArgumentException();
            if (status != null && !Set.of("ACTIVE", "INACTIVE").contains(status)) throw new IllegalArgumentException();
            if (q != null && ((q = q.strip()).isEmpty() || q.length() > 160)) throw new IllegalArgumentException();
            return new Filter(
                    Integer.parseInt(page),
                    q,
                    category == null ? null : Long.valueOf(category),
                    status == null ? null : status.equals("ACTIVE"));
        } catch (IllegalArgumentException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_CATALOG_QUERY",
                    "Informe página positiva, busca de até 160 caracteres, categoria válida e situação ACTIVE ou INACTIVE, sem parâmetros repetidos.");
        }
    }

    private static long id(String value, String code) {
        if (!value.matches("[1-9][0-9]{0,17}")) throw new CheckoutException(400, code, "Identificador inválido.");
        return Long.parseLong(value);
    }

    private static UUID key(HttpExchange exchange) {
        List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
        if (keys.size() != 1
                || !keys.getFirst()
                        .matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new CheckoutException(400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
        return UUID.fromString(keys.getFirst());
    }

    private static void allow(HttpExchange exchange, String header, String... methods) {
        if (!Arrays.asList(methods).contains(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", header);
            throw new CheckoutException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }

    private static void location(HttpExchange exchange, String path) {
        exchange.getResponseHeaders().set("Location", BASE + "/" + path);
    }

    private static void noQuery(String query) {
        if (query != null && !query.isEmpty())
            throw new CheckoutException(400, "INVALID_CATALOG_QUERY", "Esta rota não aceita parâmetros na URL.");
    }

    private static CheckoutException invalid(String code, String message) {
        return new CheckoutException(400, code, message);
    }

    private static CheckoutException notFound() {
        return new CheckoutException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
