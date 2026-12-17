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
import br.com.casadasmolduras.repository.QuoteRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class QuoteHandler extends ApiHandler {
    private final QuoteRepository quotes;
    private final SessionGuard guard;
    private final boolean admin;
    private final String root;

    public QuoteHandler(QuoteRepository quotes, SessionGuard guard, boolean admin) {
        super("em orçamento", "Não foi possível consultar ou enviar o orçamento. Tente novamente.");
        this.quotes = quotes;
        this.guard = guard;
        this.admin = admin;
        this.root = admin ? "/api/admin/quotes" : "/api/quotes";
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        boolean mutation = exchange.getRequestMethod().equals("POST");
        var user = admin ? guard.requireAdmin(exchange, mutation) : guard.requireUser(exchange, mutation);
        long actor = user.id();
        String path = exchange.getRequestURI().getPath();
        if (path.equals(root)) {
            if (exchange.getRequestMethod().equals("GET")) {
                JsonResponse.send(
                        exchange,
                        200,
                        admin
                                ? quotes.listForAdmin(
                                        filter(exchange.getRequestURI().getRawQuery()))
                                : quotes.listForCustomer(
                                        actor, filter(exchange.getRequestURI().getRawQuery())));
                return;
            }
            if (admin) {
                Methods.require(exchange, "GET");
                return;
            }
            Methods.require(exchange, "GET", "POST");
            noQuery(exchange);
            user.requireVerifiedEmail();
            var result = quotes.create(actor, Idempotency.key(exchange), parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        noQuery(exchange);
        Methods.require(exchange, "GET");
        if (!path.startsWith(root + "/")) throw ApiException.notFound();
        String suffix = path.substring(root.length() + 1);
        if (!admin && suffix.startsWith("by-key/") && suffix.split("/", -1).length == 2) {
            JsonResponse.send(exchange, 200, quotes.findByKey(actor, Idempotency.parse(suffix.substring(7))));
            return;
        }
        if (suffix.contains("/")) throw ApiException.notFound();
        long id = PathIds.parse(suffix, "INVALID_QUOTE_ID", "Identificador de orçamento inválido.");
        JsonResponse.send(exchange, 200, admin ? quotes.findForAdmin(id) : quotes.findForCustomer(actor, id));
    }

    private static QuoteFilter filter(String query) {
        try {
            Map<String, String> fields = QueryParams.parse(query, Set.of("page", "status"));
            return new QuoteFilter(QueryParams.page(fields), fields.get("status"));
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    400,
                    "INVALID_QUOTE_QUERY",
                    "Informe página positiva e situação válida, sem filtros desconhecidos ou repetidos.");
        }
    }

    private static QuoteRequest parse(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 16 * 1024);
            Map<String, String> strings = new HashMap<>();
            Map<String, BigDecimal> dimensions = new HashMap<>();
            Boolean printing = null;
            Set<String> fields = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!fields.add(name)) throw new IllegalArgumentException();
                    if (Set.of("productType", "measurementReference", "desiredFinish", "notes")
                                    .contains(name)
                            && reader.peek() == JsonToken.STRING) strings.put(name, reader.nextString());
                    else if (Set.of("widthCm", "heightCm").contains(name) && reader.peek() == JsonToken.NUMBER) {
                        String raw = reader.nextString();
                        if (!raw.matches("(0|[1-9][0-9]{0,5})(\\.[0-9]{1,2})?")) throw new IllegalArgumentException();
                        dimensions.put(name, new BigDecimal(raw));
                    } else if (name.equals("requiresPrinting") && reader.peek() == JsonToken.BOOLEAN)
                        printing = reader.nextBoolean();
                    else throw new IllegalArgumentException();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 7 || printing == null)
                    throw new IllegalArgumentException();
            }
            return new QuoteRequest(
                    strings.get("productType"),
                    dimensions.get("widthCm"),
                    dimensions.get("heightCm"),
                    strings.get("measurementReference"),
                    strings.get("desiredFinish"),
                    printing,
                    strings.get("notes"));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_QUOTE_REQUEST",
                    "Informe tipo de peça, medidas positivas com até duas casas decimais, referência, acabamento, impressão e observações válidas.");
        }
    }

    private static void noQuery(HttpExchange exchange) {
        if (QueryParams.present(exchange))
            throw new ApiException(400, "INVALID_QUOTE_QUERY", "Esta operação não aceita parâmetros na URL.");
    }
}
