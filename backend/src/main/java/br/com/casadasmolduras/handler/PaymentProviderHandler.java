package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.PaymentSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.payment.WebhookSignature;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

public class PaymentProviderHandler extends ApiHandler {
    private static final Logger LOGGER = Logger.getLogger(PaymentProviderHandler.class.getName());

    private final PaymentSettings.Mode mode;
    private final MercadoPagoCheckout checkout;
    private final String webhookSecret;

    public PaymentProviderHandler(PaymentSettings.Mode mode, MercadoPagoCheckout checkout, String webhookSecret) {
        super("na notificação de pagamento", "Não foi possível registrar a notificação.");
        this.mode = mode;
        this.checkout = checkout;
        this.webhookSecret = webhookSecret;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/api/payments/settings")) {
            Methods.require(exchange, "GET");
            if (QueryParams.present(exchange))
                throw new ApiException(400, "INVALID_QUERY", "Esta consulta não aceita parâmetros na URL.");
            JsonResponse.send(exchange, 200, Map.of("provider", mode.name()));
            return;
        }
        if (!path.equals("/api/payments/mercadopago/webhook") || checkout == null || webhookSecret == null)
            throw ApiException.notFound();
        Methods.require(exchange, "POST");
        Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
        String dataId = query.get("data.id");
        String type = query.containsKey("type") ? query.get("type") : query.get("topic");
        if (dataId == null || !"payment".equals(type)) {
            JsonResponse.send(exchange, 200, Map.of());
            return;
        }
        if (!WebhookSignature.valid(
                exchange.getRequestHeaders().getFirst("x-signature"),
                exchange.getRequestHeaders().getFirst("x-request-id"),
                dataId,
                webhookSecret)) throw new ApiException(401, "INVALID_SIGNATURE", "Assinatura inválida.");
        if (dataId.matches("[0-9]{1,30}")) {
            try {
                checkout.notified(dataId);
            } catch (IOException exception) {
                LOGGER.warning(
                        "Falha ao consultar o pagamento " + dataId + " no Mercado Pago: " + exception.getMessage());
                throw new ApiException(502, "PAYMENT_PROVIDER_UNAVAILABLE", "Mercado Pago indisponível.");
            }
        }
        JsonResponse.send(exchange, 200, Map.of());
    }

    static Map<String, String> query(String raw) {
        Map<String, String> values = new HashMap<>();
        if (raw == null || raw.isEmpty()) return values;
        for (String part : raw.split("&")) {
            String[] pair = part.split("=", 2);
            String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "";
            if (values.putIfAbsent(name, value) != null)
                throw new ApiException(400, "INVALID_QUERY", "Parâmetro repetido.");
        }
        return values;
    }
}
