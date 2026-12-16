package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.PathIds;
import br.com.casadasmolduras.http.QueryParams;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.ProposalRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class ProposalHandler extends ApiHandler {
    private final ProposalRepository proposals;
    private final SessionGuard guard;
    private final boolean admin;
    private final String root;

    public ProposalHandler(ProposalRepository proposals, SessionGuard guard, boolean admin) {
        super("em proposta", "Não foi possível consultar ou publicar a proposta. Tente novamente.");
        this.proposals = proposals;
        this.guard = guard;
        this.admin = admin;
        root = admin ? "/api/admin/quotes/" : "/api/quotes/";
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        long actor = (admin
                        ? guard.requireAdmin(
                                exchange, exchange.getRequestMethod().equals("POST"))
                        : guard.requireUser(
                                exchange, exchange.getRequestMethod().equals("POST")))
                .id();
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(root)) throw ApiException.notFound();
        String[] parts = path.substring(root.length()).split("/", -1);
        if (parts.length != 2 || !parts[1].equals("proposals")) throw ApiException.notFound();
        long id = PathIds.parse(parts[0], "INVALID_QUOTE_ID", "Identificador de orçamento inválido.");
        if (exchange.getRequestMethod().equals("GET")) {
            JsonResponse.send(
                    exchange,
                    200,
                    admin
                            ? proposals.listForAdmin(
                                    id, page(exchange.getRequestURI().getRawQuery()))
                            : proposals.listForCustomer(
                                    actor, id, page(exchange.getRequestURI().getRawQuery())));
            return;
        }
        if (admin && exchange.getRequestMethod().equals("POST")) {
            if (QueryParams.present(exchange))
                throw new ApiException(400, "INVALID_PROPOSAL_QUERY", "Publicação não aceita parâmetros na URL.");
            var result = proposals.publish(actor, id, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        if (admin) Methods.require(exchange, "GET", "POST");
        else Methods.require(exchange, "GET");
    }

    private static int page(String query) {
        try {
            return QueryParams.page(QueryParams.parse(query, Set.of("page")));
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "INVALID_PROPOSAL_QUERY", "Informe apenas page como inteiro positivo.");
        }
    }

    private static ProposalRequest parse(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 32 * 1024);
            Integer expected = null, days = null;
            String specifications = null;
            List<ProposalRequest.Component> components = null;
            Set<String> fields = new HashSet<>();
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!fields.add(name)) throw new IllegalArgumentException();
                    if (name.equals("expectedRevision") && reader.peek() == JsonToken.NUMBER)
                        expected = integer(reader);
                    else if (name.equals("productionDays") && reader.peek() == JsonToken.NUMBER) days = integer(reader);
                    else if (name.equals("specifications") && reader.peek() == JsonToken.STRING)
                        specifications = reader.nextString();
                    else if (name.equals("components")) {
                        components = new ArrayList<>();
                        reader.beginArray();
                        while (reader.hasNext()) {
                            if (components.size() == 20) throw new IllegalArgumentException();
                            String description = null, amount = null;
                            Set<String> row = new HashSet<>();
                            reader.beginObject();
                            while (reader.hasNext()) {
                                String field = reader.nextName();
                                if (!row.add(field) || reader.peek() != JsonToken.STRING)
                                    throw new IllegalArgumentException();
                                if (field.equals("description")) description = reader.nextString();
                                else if (field.equals("amount")) amount = reader.nextString();
                                else throw new IllegalArgumentException();
                            }
                            reader.endObject();
                            if (amount == null || !amount.matches("(0|[1-9][0-9]{0,9})(\\.[0-9]{1,2})?"))
                                throw new IllegalArgumentException();
                            components.add(new ProposalRequest.Component(description, new BigDecimal(amount)));
                        }
                        reader.endArray();
                    } else throw new IllegalArgumentException();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 4 || expected == null || days == null)
                    throw new IllegalArgumentException();
            }
            return new ProposalRequest(expected, specifications, components, days);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(
                    400,
                    "INVALID_PROPOSAL",
                    "Informe versão esperada, especificações, componentes com valores decimais em texto e prazo de 1 a 365 dias úteis.");
        }
    }

    private static int integer(JsonReader reader) throws IOException {
        String value = reader.nextString();
        if (!value.matches("0|[1-9][0-9]*")) throw new IllegalArgumentException();
        return Integer.parseInt(value);
    }
}
