package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.model.ProductDetail;
import br.com.casadasmolduras.model.ProductFilter;
import br.com.casadasmolduras.model.ProductPage;
import br.com.casadasmolduras.model.ProductSort;
import br.com.casadasmolduras.repository.ProductRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ProductHandler implements HttpHandler {

    private static final Logger LOGGER = Logger.getLogger(ProductHandler.class.getName());
    private static final Set<String> LIST_PARAMETERS =
            Set.of("page", "category", "q", "sort", "minPrice", "maxPrice", "widthCm", "heightCm", "finish");
    private final ProductRepository repository;

    public ProductHandler(ProductRepository repository) {
        this.repository = repository;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();

            boolean listRequest = path.equals("/api/products");
            boolean detailRequest = path.matches("/api/products/[^/]+");

            if (!listRequest && !detailRequest) {
                JsonResponse.send(
                        exchange,
                        404,
                        Map.of(
                                "error", "NOT_FOUND",
                                "message", "Recurso não encontrado."));
                return;
            }

            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.getResponseHeaders().set("Allow", "GET");

                JsonResponse.send(
                        exchange,
                        405,
                        Map.of(
                                "error", "METHOD_NOT_ALLOWED",
                                "message", "Método não permitido."));
                return;
            }

            try {
                if (listRequest) {
                    handleList(exchange);
                } else {
                    handleDetail(exchange, path);
                }
            } catch (SQLException | IllegalStateException exception) {
                LOGGER.log(Level.SEVERE, "Falha ao consultar produtos.", exception);

                JsonResponse.send(
                        exchange,
                        500,
                        Map.of(
                                "error", "INTERNAL_SERVER_ERROR",
                                "message", "Não foi possível consultar os produtos."));
            }
        }
    }

    private static ProductFilter parseListQuery(String rawQuery) {
        Map<String, String> parameters = new HashMap<>();

        if (rawQuery != null && !rawQuery.isEmpty()) {
            for (String parameter : rawQuery.split("&", -1)) {
                String[] pair = parameter.split("=", 2);
                if (pair.length != 2) {
                    throw new IllegalArgumentException("Parâmetro sem valor.");
                }

                String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                if (!LIST_PARAMETERS.contains(name) || value.isEmpty() || parameters.putIfAbsent(name, value) != null) {
                    throw new IllegalArgumentException("Parâmetro desconhecido, vazio ou repetido.");
                }
            }
        }

        String pageText = parameters.getOrDefault("page", "1");
        if (!pageText.matches("[0-9]+")) {
            throw new IllegalArgumentException("Página inválida.");
        }
        int page = Integer.parseInt(pageText);
        if (page < 1) {
            throw new IllegalArgumentException("Página inválida.");
        }

        return new ProductFilter(
                page,
                parameters.get("category"),
                parameters.get("q"),
                ProductSort.fromParameter(parameters.getOrDefault("sort", "id")),
                parsePrice(parameters.get("minPrice")),
                parsePrice(parameters.get("maxPrice")),
                parseDimension(parameters.get("widthCm")),
                parseDimension(parameters.get("heightCm")),
                parameters.get("finish"));
    }

    private static BigDecimal parsePrice(String value) {
        if (value == null) return null;
        if (!value.matches("[0-9]{1,10}(?:\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException("Preço deve usar ponto decimal e até duas casas.");
        }
        return new BigDecimal(value);
    }

    private static BigDecimal parseDimension(String value) {
        if (value == null) return null;
        if (!value.matches("[0-9]{1,6}(?:\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException("Medida deve usar ponto decimal e até duas casas.");
        }
        return new BigDecimal(value);
    }

    private void handleList(HttpExchange exchange) throws IOException, SQLException {

        ProductFilter query;
        try {
            query = parseListQuery(exchange.getRequestURI().getRawQuery());
        } catch (IllegalArgumentException exception) {
            JsonResponse.send(
                    exchange,
                    400,
                    Map.of(
                            "error", "INVALID_QUERY",
                            "message",
                                    "Parâmetros inválidos. Use page, category, q, sort, minPrice, maxPrice, widthCm, heightCm e finish nos formatos documentados, sem repetir parâmetros."));
            return;
        }

        ProductPage products = repository.findActivePage(query);
        JsonResponse.send(exchange, 200, products);
    }

    private void handleDetail(HttpExchange exchange, String path) throws IOException, SQLException {

        String rawQuery = exchange.getRequestURI().getRawQuery();

        if (rawQuery != null && !rawQuery.isEmpty()) {
            JsonResponse.send(
                    exchange,
                    400,
                    Map.of(
                            "error", "INVALID_QUERY",
                            "message", "A consulta de detalhes não aceita parâmetros."));
            return;
        }

        String idText = path.substring("/api/products/".length());
        long productId;

        try {
            if (!idText.matches("[0-9]+")) {
                throw new NumberFormatException();
            }

            productId = Long.parseLong(idText);

            if (productId < 1) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException exception) {
            JsonResponse.send(
                    exchange,
                    400,
                    Map.of(
                            "error", "INVALID_PRODUCT_ID",
                            "message", "O identificador deve ser um inteiro positivo válido."));
            return;
        }

        Optional<ProductDetail> product = repository.findActiveById(productId);

        if (product.isEmpty()) {
            JsonResponse.send(
                    exchange,
                    404,
                    Map.of(
                            "error", "PRODUCT_NOT_FOUND",
                            "message", "Produto não encontrado."));
            return;
        }

        JsonResponse.send(exchange, 200, product.get());
    }
}
