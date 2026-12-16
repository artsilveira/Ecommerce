package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.Idempotency;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.PathIds;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.AdminOrderRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.*;

public class AdminOrderHandler extends ApiHandler {
    private final AdminOrderRepository orders;
    private final SessionGuard guard;

    public AdminOrderHandler(AdminOrderRepository orders, SessionGuard guard) {
        super("na administração de pedidos", "Não foi possível concluir a operação administrativa. Tente novamente.");
        this.orders = orders;
        this.guard = guard;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        long actorId = guard.requireAdmin(exchange, exchange.getRequestMethod().equals("POST"))
                .id();
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/api/admin/orders")) {
            Methods.require(exchange, "GET");
            JsonResponse.send(
                    exchange, 200, orders.list(filter(exchange.getRequestURI().getRawQuery())));
            return;
        }
        if (QueryParams.present(exchange))
            throw new ApiException(
                    400, "INVALID_ADMIN_QUERY", "Detalhes e atualizações não aceitam parâmetros na URL.");
        String[] parts = path.split("/", -1);
        if (parts.length < 5 || !parts[1].equals("api") || !parts[2].equals("admin") || !parts[3].equals("orders"))
            throw ApiException.notFound();
        boolean transition = parts.length == 6 && parts[5].equals("transitions");
        boolean cancellation = parts.length == 6 && parts[5].equals("cancellation");
        boolean byKey = parts.length == 8 && parts[5].equals("transitions") && parts[6].equals("by-key");
        if (!transition && !cancellation && !byKey && parts.length != 5) throw ApiException.notFound();
        long id = PathIds.parse(parts[4], "INVALID_ORDER_ID", "Identificador de pedido inválido.");
        Methods.require(exchange, transition || cancellation ? "POST" : "GET");
        if (cancellation) {
            UUID key = Idempotency.key(exchange);
            Map<String, String> fields = fields(
                    exchange,
                    Set.of("expectedStatus", "reason"),
                    "INVALID_ORDER_CANCELLATION",
                    "Informe expectedStatus e motivo de 1 a 500 caracteres válidos.");
            OrderCancellationRequest request;
            try {
                request = new OrderCancellationRequest(fields.get("expectedStatus"), fields.get("reason"));
            } catch (IllegalArgumentException exception) {
                throw new ApiException(
                        400,
                        "INVALID_ORDER_CANCELLATION",
                        "Informe expectedStatus e motivo de 1 a 500 caracteres válidos.");
            }
            var result = orders.cancel(actorId, id, key, request);
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (transition) {
            UUID key = Idempotency.key(exchange);
            var result = orders.transition(actorId, id, key, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (byKey) JsonResponse.send(exchange, 200, orders.findByKey(actorId, id, Idempotency.parse(parts[7])));
        else JsonResponse.send(exchange, 200, orders.find(id));
    }

    private static AdminOrderFilter filter(String query) {
        try {
            Map<String, String> fields = QueryParams.parse(query, Set.of("page", "status", "fulfillmentMethod"));
            return new AdminOrderFilter(
                    QueryParams.page(fields), fields.get("status"), fields.get("fulfillmentMethod"));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(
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
            throw new ApiException(
                    400,
                    "INVALID_ORDER_TRANSITION",
                    "Informe expectedStatus, newStatus e motivo de 1 a 500 caracteres válidos.");
        }
    }

    private static Map<String, String> fields(HttpExchange exchange, Set<String> names, String code, String message)
            throws IOException {
        try {
            String json = RequestBody.json(exchange, 8 * 1024);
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
            throw new ApiException(400, code, message);
        }
    }
}
