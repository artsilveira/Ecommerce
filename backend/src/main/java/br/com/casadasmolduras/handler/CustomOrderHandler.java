package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.Idempotency;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.PathIds;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.CustomOrderPaymentRepository;
import br.com.casadasmolduras.repository.CustomOrderRepository;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class CustomOrderHandler extends ApiHandler {
    private final CustomOrderRepository orders;
    private final CustomOrderPaymentRepository payments;
    private final SessionGuard guard;
    private final boolean admin;
    private final MercadoPagoCheckout checkout;

    public CustomOrderHandler(
            CustomOrderRepository orders, CustomOrderPaymentRepository payments, SessionGuard guard, boolean admin) {
        this(orders, payments, guard, admin, null);
    }

    public CustomOrderHandler(
            CustomOrderRepository orders,
            CustomOrderPaymentRepository payments,
            SessionGuard guard,
            boolean admin,
            MercadoPagoCheckout checkout) {
        super("em encomenda", "Não foi possível concluir a operação da encomenda. Tente novamente.");
        this.orders = orders;
        this.payments = payments;
        this.guard = guard;
        this.admin = admin;
        this.checkout = checkout;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery(),
                method = exchange.getRequestMethod();
        String quotes = admin ? "/api/admin/quotes/" : "/api/quotes/",
                list = admin ? "/api/admin/custom-orders" : "/api/custom-orders";
        if (path.startsWith(quotes)) {
            String[] parts = path.substring(quotes.length()).split("/", -1);
            long quoteId = PathIds.parse(parts[0], "INVALID_QUOTE_ID", "Identificador de orçamento inválido.");
            noQuery(query);
            if (parts.length == 2 && parts[1].equals("custom-order")) {
                allow(exchange, "GET");
                JsonResponse.send(
                        exchange,
                        200,
                        admin
                                ? orders.findByQuoteForAdmin(quoteId)
                                : orders.findByQuoteForCustomer(user(exchange, false), quoteId));
                return;
            }
            if (!admin && parts.length == 2 && parts[1].equals("approval")) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                UUID key = Idempotency.key(exchange);
                Parsed body = parse(exchange, true);
                var result = orders.approve(userId, quoteId, body.request(), body.reviewHash(), key);
                exchange.getResponseHeaders()
                        .set("Location", "/api/custom-orders/" + result.order().id());
                JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                return;
            }
            if (!admin && parts.length == 3 && parts[1].equals("approval") && parts[2].equals("review")) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                JsonResponse.send(
                        exchange,
                        200,
                        orders.review(userId, quoteId, parse(exchange, false).request()));
                return;
            }
            throw ApiException.notFound();
        }
        if (path.equals(list)) {
            allow(exchange, "GET");
            String status;
            int page;
            try {
                Map<String, String> params =
                        QueryParams.parse(query, admin ? Set.of("page", "status") : Set.of("page"));
                status = params.get("status");
                page = QueryParams.page(params);
                if (status != null && !CustomOrderRepository.STATUSES.contains(status))
                    throw new IllegalArgumentException();
            } catch (IllegalArgumentException exception) {
                throw invalidQuery();
            }
            JsonResponse.send(
                    exchange,
                    200,
                    admin ? orders.listForAdmin(status, page) : orders.listForCustomer(user(exchange, false), page));
            return;
        }
        if (path.startsWith(list + "/")) {
            String rest = path.substring(list.length() + 1);
            noQuery(query);
            if (!admin && rest.startsWith("by-key/")) {
                allow(exchange, "GET");
                long userId = user(exchange, false);
                UUID key = Idempotency.parse(rest.substring("by-key/".length()));
                JsonResponse.send(exchange, 200, orders.findByKey(userId, key));
                return;
            }
            String[] parts = rest.split("/", -1);
            long id = PathIds.parse(parts[0], "INVALID_CUSTOM_ORDER_ID", "Identificador de encomenda inválido.");
            if (parts.length == 1) {
                allow(exchange, "GET");
                JsonResponse.send(
                        exchange,
                        200,
                        admin ? orders.findForAdmin(id) : orders.findForCustomer(user(exchange, false), id));
                return;
            }
            if (!admin && parts.length == 2 && parts[1].equals("cancel")) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                RequestBody.requireEmpty(exchange, "Cancelamento não aceita corpo.");
                JsonResponse.send(exchange, 200, orders.cancel(userId, id));
                return;
            }
            String section = admin ? "transitions" : "payments";
            if (!parts[1].equals(section)) throw ApiException.notFound();
            if (parts.length == 2 && !admin) {
                allow(exchange, "GET");
                JsonResponse.send(exchange, 200, payments.list(user(exchange, false), id));
                return;
            }
            if (!admin
                    && checkout != null
                    && parts.length == 3
                    && (parts[2].equals("checkout") || parts[2].equals("sync"))) {
                allow(exchange, "POST");
                long userId = user(exchange, true);
                RequestBody.requireEmpty(exchange, "Esta ação não aceita corpo.");
                if (parts[2].equals("checkout"))
                    JsonResponse.send(exchange, 201, Map.of("checkoutUrl", checkout.startCustom(userId, id)));
                else JsonResponse.send(exchange, 200, checkout.syncCustom(userId, id));
                return;
            }
            if ((!admin && checkout == null && parts.length == 3 && parts[2].equals("simulate"))
                    || (admin && parts.length == 2)) {
                allow(exchange, "POST");
                long actor = user(exchange, true);
                UUID key = Idempotency.key(exchange);
                if (admin) {
                    var result = orders.transition(actor, id, key, transition(exchange));
                    JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                } else {
                    var result = payments.simulate(actor, id, key, PaymentHandler.parse(exchange));
                    JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
                }
                return;
            }
            if (parts.length == 4 && parts[2].equals("by-key")) {
                allow(exchange, "GET");
                long actor = user(exchange, false);
                UUID key = Idempotency.parse(parts[3]);
                JsonResponse.send(
                        exchange,
                        200,
                        admin ? orders.findTransition(actor, id, key) : payments.findByKey(actor, id, key));
                return;
            }
            throw ApiException.notFound();
        }
        throw ApiException.notFound();
    }

    private long user(HttpExchange exchange, boolean mutation) throws SQLException {
        return (admin ? guard.requireAdmin(exchange, mutation) : guard.requireUser(exchange, mutation)).id();
    }

    private void allow(HttpExchange exchange, String method) throws SQLException {
        Methods.require(exchange, method);
        if (admin) user(exchange, false);
    }

    private static CustomOrderTransitionRequest transition(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 8 * 1024);
            Map<String, String> fields = new HashMap<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!Set.of("expectedStatus", "newStatus", "reason").contains(name)
                            || fields.containsKey(name)
                            || reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                    fields.put(name, reader.nextString());
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 3) throw new IllegalArgumentException();
            }
            return new CustomOrderTransitionRequest(
                    fields.get("expectedStatus"), fields.get("newStatus"), fields.get("reason"));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_CUSTOM_ORDER_TRANSITION",
                    "Informe situação esperada, nova situação e motivo de 1 a 500 caracteres.");
        }
    }

    private static void noQuery(String query) {
        if (query != null && !query.isEmpty()) throw invalidQuery();
    }

    public record Parsed(ApprovalRequest request, String reviewHash) {}

    static Parsed parse(HttpExchange exchange, boolean approval) throws IOException {
        try {
            return parse(RequestBody.json(exchange, 16 * 1024), approval);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_APPROVAL",
                    "Informe a versão da proposta, o destinatário e uma modalidade válida. Entrega exige endereço e zona atendida.");
        }
    }

    static Parsed parse(String json, boolean approval) throws IOException {
        Map<String, String> strings = new HashMap<>();
        Set<String> fields = new HashSet<>();
        Integer revision = null;
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!fields.add(name)) throw new IllegalArgumentException();
                if (name.equals("revisionNumber")) {
                    if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                    String value = reader.nextString();
                    if (!value.matches("[1-9][0-9]{0,9}") || Long.parseLong(value) > Integer.MAX_VALUE)
                        throw new IllegalArgumentException();
                    revision = Integer.parseInt(value);
                } else if (Set.of("fulfillmentMethod", "recipientName", "deliveryZone", "deliveryAddress")
                                .contains(name)
                        || (approval && name.equals("reviewHash"))) {
                    if (reader.peek() == JsonToken.NULL
                            && (name.equals("deliveryZone") || name.equals("deliveryAddress"))) {
                        reader.nextNull();
                        strings.put(name, null);
                    } else {
                        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                        strings.put(name, reader.nextString());
                    }
                } else throw new IllegalArgumentException();
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
        }
        String hash = strings.get("reviewHash");
        if (revision == null || (approval && (hash == null || !hash.matches("[0-9a-f]{64}"))))
            throw new IllegalArgumentException();
        return new Parsed(
                new ApprovalRequest(
                        revision,
                        strings.get("fulfillmentMethod"),
                        strings.get("recipientName"),
                        strings.get("deliveryZone"),
                        strings.get("deliveryAddress")),
                hash);
    }

    private static ApiException invalidQuery() {
        return new ApiException(400, "INVALID_CUSTOM_ORDER_QUERY", "Parâmetros de consulta inválidos.");
    }
}
