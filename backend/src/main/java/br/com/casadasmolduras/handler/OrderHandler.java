package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import br.com.casadasmolduras.http.CheckoutJson;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.repository.OrderRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

public class OrderHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(OrderHandler.class.getName());
    private final OrderRepository orders;
    private final SessionGuard guard;
    private final CheckoutSettings settings;

    public OrderHandler(OrderRepository orders, SessionGuard guard, CheckoutSettings settings) {
        this.orders = orders;
        this.guard = guard;
        this.settings = settings;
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
                LOGGER.log(Level.SEVERE, "Falha em pedido. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação do pedido. Tente novamente.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna em pedido. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir a operação do pedido. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        if (exchange.getRequestURI().getRawQuery() != null
                && !exchange.getRequestURI().getRawQuery().isEmpty())
            throw new CheckoutException(400, "INVALID_QUERY", "Pedidos não aceitam parâmetros na URL nesta versão.");
        if (path.equals("/api/checkout/options")) {
            method(exchange, "GET");
            JsonResponse.send(
                    exchange,
                    200,
                    Map.of(
                            "pickupFee",
                            settings.shippingFee("PICKUP", null),
                            "centralFee",
                            settings.centralFee(),
                            "neighborhoodsFee",
                            settings.neighborhoodsFee()));
            return;
        }
        if (path.equals("/api/checkout/review")) {
            method(exchange, "POST");
            long userId = guard.requireUser(exchange, true).id();
            JsonResponse.send(
                    exchange, 200, orders.review(userId, parse(exchange, false).request()));
            return;
        }
        if (path.equals("/api/orders")) {
            if (exchange.getRequestMethod().equals("GET")) {
                long userId = guard.requireUser(exchange, false).id();
                JsonResponse.send(exchange, 200, orders.list(userId));
                return;
            }
            method(exchange, "GET, POST");
            long userId = guard.requireUser(exchange, true).id();
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1)
                throw new CheckoutException(
                        400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
            UUID key = uuid(keys.getFirst());
            var body = parse(exchange, true);
            var result = orders.create(userId, body.request(), body.reviewHash(), key);
            exchange.getResponseHeaders()
                    .set("Location", "/api/orders/" + result.order().id());
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result.order());
            return;
        }
        if (path.startsWith("/api/orders/by-key/")) {
            method(exchange, "GET");
            long userId = guard.requireUser(exchange, false).id();
            JsonResponse.send(
                    exchange, 200, orders.findByKey(userId, uuid(path.substring("/api/orders/by-key/".length()))));
            return;
        }
        String[] segments = path.split("/", -1);
        if (segments.length == 5
                && segments[4].equals("refunds")
                && segments[1].equals("api")
                && segments[2].equals("orders")) {
            long id;
            try {
                if (!segments[3].matches("[1-9][0-9]*")) throw new NumberFormatException();
                id = Long.parseLong(segments[3]);
            } catch (NumberFormatException exception) {
                throw new CheckoutException(400, "INVALID_ORDER_ID", "Identificador de pedido inválido.");
            }
            method(exchange, "GET");
            long userId = guard.requireUser(exchange, false).id();
            JsonResponse.send(exchange, 200, orders.refunds(userId, id));
            return;
        }
        if ((segments.length == 4 || (segments.length == 5 && segments[4].equals("cancel")))
                && segments[1].equals("api")
                && segments[2].equals("orders")) {
            long id;
            try {
                if (!segments[3].matches("[1-9][0-9]*")) throw new NumberFormatException();
                id = Long.parseLong(segments[3]);
            } catch (NumberFormatException exception) {
                throw new CheckoutException(400, "INVALID_ORDER_ID", "Identificador de pedido inválido.");
            }
            boolean cancel = segments.length == 5;
            method(exchange, cancel ? "POST" : "GET");
            long userId = guard.requireUser(exchange, cancel).id();
            if (cancel && exchange.getRequestBody().readNBytes(1).length != 0)
                throw new CheckoutException(400, "INVALID_REQUEST", "Cancelamento não aceita corpo.");
            JsonResponse.send(exchange, 200, cancel ? orders.cancel(userId, id) : orders.find(userId, id));
            return;
        }
        throw new CheckoutException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void method(HttpExchange exchange, String allowed) {
        boolean valid = allowed.equals("GET, POST")
                ? exchange.getRequestMethod().equals("POST")
                        || exchange.getRequestMethod().equals("GET")
                : exchange.getRequestMethod().equals(allowed);
        if (!valid) {
            exchange.getResponseHeaders().set("Allow", allowed);
            throw new CheckoutException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }

    private static UUID uuid(String value) {
        if (value == null
                || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new CheckoutException(400, "INVALID_IDEMPOTENCY_KEY", "Chave UUID inválida.");
        return UUID.fromString(value);
    }

    private static CheckoutJson.Parsed parse(HttpExchange exchange, boolean creation) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new CheckoutException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(32769);
        if (bytes.length > 32768) throw new CheckoutException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 32 KiB.");
        try {
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return CheckoutJson.parse(json, creation);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_CHECKOUT",
                    "Informe itens únicos, quantidades inteiras de 1 a 99, destinatário e modalidade válidos. Entrega exige endereço e zona atendida.");
        }
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
