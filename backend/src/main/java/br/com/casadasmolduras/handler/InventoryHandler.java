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
import br.com.casadasmolduras.repository.InventoryRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class InventoryHandler extends ApiHandler {
    private static final String PATH = "/api/admin/inventory";
    private final InventoryRepository inventory;
    private final SessionGuard guard;

    public InventoryHandler(InventoryRepository inventory, SessionGuard guard) {
        super("na gestão de estoque", "Não foi possível consultar ou atualizar o estoque. Tente novamente.");
        this.inventory = inventory;
        this.guard = guard;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        long actor = guard.requireAdmin(exchange, exchange.getRequestMethod().equals("POST"))
                .id();
        String path = exchange.getRequestURI().getPath();
        if (path.equals(PATH)) {
            Methods.require(exchange, "GET");
            JsonResponse.send(
                    exchange,
                    200,
                    inventory.list(filter(exchange.getRequestURI().getRawQuery())));
            return;
        }
        if (QueryParams.present(exchange))
            throw new ApiException(400, "INVALID_INVENTORY_QUERY", "Detalhes e ajustes não aceitam parâmetros na URL.");
        String[] parts = path.split("/", -1);
        if (parts.length < 5 || !path.startsWith(PATH + "/")) throw ApiException.notFound();
        boolean adjustment = parts.length == 6 && parts[5].equals("adjustments");
        boolean recovery = parts.length == 8 && parts[5].equals("adjustments") && parts[6].equals("by-key");
        if (!adjustment && !recovery && parts.length != 5) throw ApiException.notFound();
        long variantId = PathIds.parse(parts[4], "INVALID_VARIANT_ID", "Identificador de variação inválido.");
        Methods.require(exchange, adjustment ? "POST" : "GET");
        if (adjustment) {
            var result = inventory.adjust(actor, variantId, Idempotency.key(exchange), parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
        } else if (recovery)
            JsonResponse.send(exchange, 200, inventory.findByKey(actor, variantId, Idempotency.parse(parts[7])));
        else JsonResponse.send(exchange, 200, inventory.find(variantId));
    }

    private static InventoryFilter filter(String query) {
        try {
            Map<String, String> fields = QueryParams.parse(query, Set.of("page", "q", "lowStock"));
            String low = fields.getOrDefault("lowStock", "false");
            if (!Set.of("true", "false").contains(low)) throw new IllegalArgumentException();
            return new InventoryFilter(QueryParams.page(fields), fields.get("q"), low.equals("true"));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(
                    400,
                    "INVALID_INVENTORY_QUERY",
                    "Informe página positiva, busca válida e lowStock true ou false, sem parâmetros repetidos.");
        }
    }

    private static StockAdjustmentRequest parse(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 8 * 1024);
            Integer delta = null;
            String reason = null;
            Set<String> seen = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!seen.add(name)) throw new IllegalArgumentException();
                    if (name.equals("stockDelta") && reader.peek() == JsonToken.NUMBER) {
                        String raw = reader.nextString();
                        if (!raw.matches("-?(0|[1-9][0-9]*)")) throw new IllegalArgumentException();
                        delta = Integer.valueOf(raw);
                    } else if (name.equals("reason") && reader.peek() == JsonToken.STRING) reason = reader.nextString();
                    else throw new IllegalArgumentException();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || delta == null || reason == null)
                    throw new IllegalArgumentException();
            }
            return new StockAdjustmentRequest(delta, reason);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new ApiException(
                    400,
                    "INVALID_STOCK_ADJUSTMENT",
                    "Informe stockDelta inteiro entre -1000000 e 1000000, diferente de zero, e motivo de 1 a 500 caracteres válidos.");
        }
    }
}
