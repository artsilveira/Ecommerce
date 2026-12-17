package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.CheckoutJson;
import br.com.casadasmolduras.http.Idempotency;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.PathIds;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.repository.OrderRepository;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

public class OrderHandler extends ApiHandler {
    private final OrderRepository orders;
    private final SessionGuard guard;
    private final CheckoutSettings settings;

    public OrderHandler(OrderRepository orders, SessionGuard guard, CheckoutSettings settings) {
        super("em pedido", "Não foi possível concluir a operação do pedido. Tente novamente.");
        this.orders = orders;
        this.guard = guard;
        this.settings = settings;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        if (QueryParams.present(exchange))
            throw new ApiException(400, "INVALID_QUERY", "Pedidos não aceitam parâmetros na URL nesta versão.");
        if (path.equals("/api/checkout/options")) {
            Methods.require(exchange, "GET");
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
            Methods.require(exchange, "POST");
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
            Methods.require(exchange, "GET", "POST");
            var user = guard.requireUser(exchange, true);
            user.requireVerifiedEmail();
            long userId = user.id();
            var key = Idempotency.key(exchange);
            var body = parse(exchange, true);
            var result = orders.create(userId, body.request(), body.reviewHash(), key);
            exchange.getResponseHeaders()
                    .set("Location", "/api/orders/" + result.order().id());
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result.order());
            return;
        }
        if (path.startsWith("/api/orders/by-key/")) {
            Methods.require(exchange, "GET");
            long userId = guard.requireUser(exchange, false).id();
            JsonResponse.send(
                    exchange,
                    200,
                    orders.findByKey(userId, Idempotency.parse(path.substring("/api/orders/by-key/".length()))));
            return;
        }
        String[] segments = path.split("/", -1);
        if (segments.length == 5
                && segments[4].equals("refunds")
                && segments[1].equals("api")
                && segments[2].equals("orders")) {
            long id = PathIds.parse(segments[3], "INVALID_ORDER_ID", "Identificador de pedido inválido.");
            Methods.require(exchange, "GET");
            long userId = guard.requireUser(exchange, false).id();
            JsonResponse.send(exchange, 200, orders.refunds(userId, id));
            return;
        }
        if ((segments.length == 4 || (segments.length == 5 && segments[4].equals("cancel")))
                && segments[1].equals("api")
                && segments[2].equals("orders")) {
            long id = PathIds.parse(segments[3], "INVALID_ORDER_ID", "Identificador de pedido inválido.");
            boolean cancel = segments.length == 5;
            Methods.require(exchange, cancel ? "POST" : "GET");
            long userId = guard.requireUser(exchange, cancel).id();
            if (cancel) RequestBody.requireEmpty(exchange, "Cancelamento não aceita corpo.");
            JsonResponse.send(exchange, 200, cancel ? orders.cancel(userId, id) : orders.find(userId, id));
            return;
        }
        throw ApiException.notFound();
    }

    private static CheckoutJson.Parsed parse(HttpExchange exchange, boolean creation) throws IOException {
        try {
            return CheckoutJson.parse(RequestBody.json(exchange, 32 * 1024), creation);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new ApiException(
                    400,
                    "INVALID_CHECKOUT",
                    "Informe itens únicos, quantidades inteiras de 1 a 99, destinatário e modalidade válidos. Entrega exige endereço e zona atendida.");
        }
    }
}
