package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.PaymentRequest;
import br.com.casadasmolduras.repository.PaymentRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class PaymentHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(PaymentHandler.class.getName());
    private final PaymentRepository payments;
    private final SessionGuard guard;

    public PaymentHandler(PaymentRepository payments, SessionGuard guard) {
        this.payments = payments;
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
                LOGGER.log(Level.SEVERE, "Falha no pagamento simulado. SQLState: {0}", exception.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir o pagamento simulado. Tente novamente com a mesma confirmação.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna no pagamento simulado. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível concluir o pagamento simulado. Tente novamente com a mesma confirmação.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        if (exchange.getRequestURI().getRawQuery() != null
                && !exchange.getRequestURI().getRawQuery().isEmpty())
            throw new CheckoutException(400, "INVALID_QUERY", "Pagamentos não aceitam parâmetros na URL.");
        String[] parts = exchange.getRequestURI().getPath().split("/", -1);
        if (parts.length < 5 || !parts[1].equals("api") || !parts[2].equals("orders") || !parts[4].equals("payments"))
            throw notFound();
        boolean creation = parts.length == 6 && parts[5].equals("simulate");
        boolean byKey = parts.length == 7 && parts[5].equals("by-key");
        if (!creation && !byKey && parts.length != 5) throw notFound();
        long orderId;
        try {
            if (!parts[3].matches("[1-9][0-9]*")) throw new NumberFormatException();
            orderId = Long.parseLong(parts[3]);
        } catch (NumberFormatException exception) {
            throw new CheckoutException(400, "INVALID_ORDER_ID", "Identificador de pedido inválido.");
        }
        String method = creation ? "POST" : "GET";
        if (!exchange.getRequestMethod().equals(method)) {
            exchange.getResponseHeaders().set("Allow", method);
            throw new CheckoutException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
        long userId = guard.requireUser(exchange, creation).id();
        if (creation) {
            List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
            if (keys.size() != 1)
                throw new CheckoutException(
                        400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
            UUID key = uuid(keys.getFirst());
            var result = payments.simulate(userId, orderId, key, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (byKey) JsonResponse.send(exchange, 200, payments.findByKey(userId, orderId, uuid(parts[6])));
        else JsonResponse.send(exchange, 200, payments.list(userId, orderId));
    }

    static PaymentRequest parse(HttpExchange exchange) throws IOException {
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
                    if (!Set.of("paymentMethod", "outcome").contains(name)
                            || fields.containsKey(name)
                            || reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                    fields.put(name, reader.nextString());
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 2) throw new IllegalArgumentException();
            }
            return new PaymentRequest(fields.get("paymentMethod"), fields.get("outcome"));
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new CheckoutException(
                    400,
                    "INVALID_PAYMENT",
                    "Informe somente paymentMethod (PIX ou CARD) e outcome (APPROVED ou DECLINED) para simular o pagamento.");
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
