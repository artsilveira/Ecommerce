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
import br.com.casadasmolduras.model.PaymentRequest;
import br.com.casadasmolduras.repository.PaymentRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.*;

public class PaymentHandler extends ApiHandler {
    private final PaymentRepository payments;
    private final SessionGuard guard;

    public PaymentHandler(PaymentRepository payments, SessionGuard guard) {
        super(
                "no pagamento simulado",
                "Não foi possível concluir o pagamento simulado. Tente novamente com a mesma confirmação.");
        this.payments = payments;
        this.guard = guard;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        if (QueryParams.present(exchange))
            throw new ApiException(400, "INVALID_QUERY", "Pagamentos não aceitam parâmetros na URL.");
        String[] parts = exchange.getRequestURI().getPath().split("/", -1);
        if (parts.length < 5 || !parts[1].equals("api") || !parts[2].equals("orders") || !parts[4].equals("payments"))
            throw ApiException.notFound();
        boolean creation = parts.length == 6 && parts[5].equals("simulate");
        boolean byKey = parts.length == 7 && parts[5].equals("by-key");
        if (!creation && !byKey && parts.length != 5) throw ApiException.notFound();
        long orderId = PathIds.parse(parts[3], "INVALID_ORDER_ID", "Identificador de pedido inválido.");
        Methods.require(exchange, creation ? "POST" : "GET");
        long userId = guard.requireUser(exchange, creation).id();
        if (creation) {
            var result = payments.simulate(userId, orderId, Idempotency.key(exchange), parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (byKey)
            JsonResponse.send(exchange, 200, payments.findByKey(userId, orderId, Idempotency.parse(parts[6])));
        else JsonResponse.send(exchange, 200, payments.list(userId, orderId));
    }

    static PaymentRequest parse(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 8 * 1024);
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
            throw new ApiException(
                    400,
                    "INVALID_PAYMENT",
                    "Informe somente paymentMethod (PIX ou CARD) e outcome (APPROVED ou DECLINED) para simular o pagamento.");
        }
    }
}
