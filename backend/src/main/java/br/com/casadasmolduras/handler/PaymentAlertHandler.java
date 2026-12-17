package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.PathIds;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.repository.PaymentAlertRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;

public class PaymentAlertHandler extends ApiHandler {
    private static final String BASE = "/api/admin/payment-alerts";
    private final PaymentAlertRepository alerts;
    private final SessionGuard guard;

    public PaymentAlertHandler(PaymentAlertRepository alerts, SessionGuard guard) {
        super("nos alertas de pagamento", "Não foi possível consultar ou atualizar os alertas. Tente novamente.");
        this.alerts = alerts;
        this.guard = guard;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery();
        long actor = guard.requireAdmin(exchange, exchange.getRequestMethod().equals("POST"))
                .id();
        if (path.equals(BASE)) {
            Methods.require(exchange, "GET");
            String status;
            try {
                Map<String, String> params = QueryParams.parse(query, Set.of("status"));
                status = params.getOrDefault("status", "OPEN");
                if (!Set.of("OPEN", "RESOLVED").contains(status)) throw new IllegalArgumentException();
            } catch (IllegalArgumentException exception) {
                throw new ApiException(400, "INVALID_PAYMENT_ALERT_QUERY", "Use status OPEN ou RESOLVED.");
            }
            JsonResponse.send(exchange, 200, alerts.list(status.equals("RESOLVED")));
            return;
        }
        if (!path.startsWith(BASE + "/")) throw ApiException.notFound();
        if (query != null && !query.isEmpty())
            throw new ApiException(400, "INVALID_PAYMENT_ALERT_QUERY", "Esta rota não aceita parâmetros.");
        String[] parts = path.substring(BASE.length() + 1).split("/", -1);
        if (parts.length != 2 || !parts[1].equals("resolve")) throw ApiException.notFound();
        long id = PathIds.parse(parts[0], "INVALID_PAYMENT_ALERT_ID", "Identificador de alerta inválido.");
        Methods.require(exchange, "POST");
        JsonResponse.send(exchange, 200, alerts.resolve(actor, id, resolution(exchange)));
    }

    static String resolution(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 8 * 1024);
            String resolution = null;
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!reader.nextName().equals("resolution")
                            || resolution != null
                            || reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                    resolution = reader.nextString().strip();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
            }
            if (resolution == null || resolution.isEmpty() || resolution.length() > 500)
                throw new IllegalArgumentException();
            return resolution;
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new ApiException(
                    400, "INVALID_PAYMENT_ALERT_RESOLUTION", "Descreva o que foi feito em 1 a 500 caracteres.");
        }
    }
}
