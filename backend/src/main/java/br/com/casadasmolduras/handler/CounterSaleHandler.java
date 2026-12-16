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
import br.com.casadasmolduras.model.CounterSaleRequest;
import br.com.casadasmolduras.repository.CounterSaleRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.*;

public class CounterSaleHandler extends ApiHandler {
    private static final String BASE = "/api/admin/counter-sales";
    private static final String INVALID =
            "Informe de 1 a 50 variações sem repetir, quantidades inteiras de 1 a 1000, forma de pagamento CASH, PIX ou CARD, total esperado e, se quiser, nome do cliente (até 150) e observação (até 500).";
    private final CounterSaleRepository sales;
    private final SessionGuard guard;

    public CounterSaleHandler(CounterSaleRepository sales, SessionGuard guard) {
        super("na venda de balcão", "Não foi possível consultar ou registrar a venda. Tente novamente.");
        this.sales = sales;
        this.guard = guard;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath(),
                query = exchange.getRequestURI().getRawQuery(),
                method = exchange.getRequestMethod();
        long actor = guard.requireAdmin(exchange, method.equals("POST")).id();
        if (path.equals(BASE)) {
            Methods.require(exchange, "GET", "POST");
            if (method.equals("GET")) {
                JsonResponse.send(exchange, 200, sales.list(page(query)));
                return;
            }
            noQuery(query);
            var result = sales.create(actor, Idempotency.key(exchange), request(exchange));
            exchange.getResponseHeaders()
                    .set("Location", BASE + "/" + result.sale().id());
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        if (!path.startsWith(BASE + "/")) throw ApiException.notFound();
        noQuery(query);
        String[] parts = path.substring(BASE.length() + 1).split("/", -1);
        Methods.require(exchange, "GET");
        if (parts.length == 2 && parts[0].equals("by-key")) {
            JsonResponse.send(exchange, 200, sales.findByKey(actor, Idempotency.parse(parts[1])));
            return;
        }
        if (parts.length != 1) throw ApiException.notFound();
        long id = PathIds.parse(parts[0], "INVALID_COUNTER_SALE_ID", "Identificador de venda inválido.");
        JsonResponse.send(exchange, 200, sales.find(id));
    }

    static CounterSaleRequest request(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 16 * 1024);
            List<CounterSaleRequest.Item> items = null;
            String payment = null, customer = null, notes = null;
            BigDecimal total = null;
            Set<String> seen = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!seen.add(name)) throw new IllegalArgumentException();
                    switch (name) {
                        case "items" -> items = items(reader);
                        case "paymentMethod" -> payment = string(reader, false);
                        case "customerName" -> customer = string(reader, true);
                        case "notes" -> notes = string(reader, true);
                        case "expectedTotal" -> {
                            if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                            String raw = reader.nextString();
                            if (!raw.matches("(0|[1-9][0-9]{0,11})(\\.[0-9]{1,2})?"))
                                throw new IllegalArgumentException();
                            total = new BigDecimal(raw);
                        }
                        default -> throw new IllegalArgumentException();
                    }
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT
                        || !seen.equals(Set.of("items", "paymentMethod", "customerName", "notes", "expectedTotal")))
                    throw new IllegalArgumentException();
            }
            return new CounterSaleRequest(items, payment, customer, notes, total);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new ApiException(400, "INVALID_COUNTER_SALE", INVALID);
        }
    }

    private static List<CounterSaleRequest.Item> items(JsonReader reader) throws IOException {
        List<CounterSaleRequest.Item> items = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (items.size() >= CounterSaleRequest.MAX_ITEMS) throw new IllegalArgumentException();
            Long variant = null;
            Integer quantity = null;
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                String raw = reader.nextString();
                if (name.equals("variantId") && variant == null && raw.matches("[1-9][0-9]{0,17}"))
                    variant = Long.parseLong(raw);
                else if (name.equals("quantity") && quantity == null && raw.matches("[1-9][0-9]{0,3}"))
                    quantity = Integer.parseInt(raw);
                else throw new IllegalArgumentException();
            }
            reader.endObject();
            if (variant == null || quantity == null) throw new IllegalArgumentException();
            items.add(new CounterSaleRequest.Item(variant, quantity));
        }
        reader.endArray();
        return items;
    }

    private static String string(JsonReader reader, boolean nullable) throws IOException {
        if (nullable && reader.peek() == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
        return reader.nextString();
    }

    private static int page(String query) {
        try {
            return QueryParams.page(QueryParams.parse(query, Set.of("page")));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(400, "INVALID_COUNTER_SALE_QUERY", "Informe apenas page positiva.");
        }
    }

    private static void noQuery(String query) {
        if (query != null && !query.isEmpty())
            throw new ApiException(400, "INVALID_COUNTER_SALE_QUERY", "Esta rota não aceita parâmetros na URL.");
    }
}
