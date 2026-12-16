package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.*;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.repository.ProposalRepository;
import com.google.gson.Strictness;
import com.google.gson.stream.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.*;

public class ProposalHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(ProposalHandler.class.getName());
    private final ProposalRepository proposals;
    private final SessionGuard guard;
    private final boolean admin;
    private final String root;

    public ProposalHandler(ProposalRepository proposals, SessionGuard guard, boolean admin) {
        this.proposals = proposals;
        this.guard = guard;
        this.admin = admin;
        root = admin ? "/api/admin/quotes/" : "/api/quotes/";
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            try {
                dispatch(exchange);
            } catch (AuthenticationException e) {
                error(exchange, 401, "UNAUTHORIZED", "Entre na sua conta para continuar.");
            } catch (ForbiddenRequestException e) {
                error(exchange, 403, "FORBIDDEN", "Origem ou token CSRF inválido. Atualize sua sessão.");
            } catch (ApiException e) {
                error(exchange, e.status(), e.code(), e.getMessage());
            } catch (SQLException e) {
                LOGGER.log(Level.SEVERE, "Falha em proposta. SQLState: {0}", e.getSQLState());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou publicar a proposta. Tente novamente.");
            } catch (RuntimeException e) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna em proposta. Tipo: {0}",
                        e.getClass().getSimpleName());
                error(
                        exchange,
                        500,
                        "INTERNAL_SERVER_ERROR",
                        "Não foi possível consultar ou publicar a proposta. Tente novamente.");
            }
        }
    }

    private void dispatch(HttpExchange exchange) throws SQLException, IOException {
        long actor = (admin
                        ? guard.requireAdmin(
                                exchange, exchange.getRequestMethod().equals("POST"))
                        : guard.requireUser(
                                exchange, exchange.getRequestMethod().equals("POST")))
                .id();
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(root)) throw notFound();
        String[] parts = path.substring(root.length()).split("/", -1);
        if (parts.length != 2 || !parts[1].equals("proposals")) throw notFound();
        long id;
        try {
            if (!parts[0].matches("[1-9][0-9]*")) throw new NumberFormatException();
            id = Long.parseLong(parts[0]);
        } catch (NumberFormatException e) {
            throw new ApiException(400, "INVALID_QUOTE_ID", "Identificador de orçamento inválido.");
        }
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
            if (exchange.getRequestURI().getRawQuery() != null
                    && !exchange.getRequestURI().getRawQuery().isEmpty())
                throw new ApiException(400, "INVALID_PROPOSAL_QUERY", "Publicação não aceita parâmetros na URL.");
            var result = proposals.publish(actor, id, parse(exchange));
            JsonResponse.send(exchange, result.replayed() ? 200 : 201, result);
            return;
        }
        exchange.getResponseHeaders().set("Allow", admin ? "GET, POST" : "GET");
        throw new ApiException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
    }

    private static int page(String query) {
        try {
            if (query == null || query.isEmpty()) return 1;
            String[] pair = query.split("=", -1);
            if (pair.length != 2
                    || !URLDecoder.decode(pair[0], StandardCharsets.UTF_8).equals("page"))
                throw new IllegalArgumentException();
            String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            if (!value.matches("[1-9][0-9]*")) throw new IllegalArgumentException();
            return Integer.parseInt(value);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "INVALID_PROPOSAL_QUERY", "Informe apenas page como inteiro positivo.");
        }
    }

    private static ProposalRequest parse(HttpExchange exchange) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(32769);
        if (bytes.length > 32768) throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Corpo excede 32 KiB.");
        try {
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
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

    private static ApiException notFound() {
        return new ApiException(404, "NOT_FOUND", "Recurso não encontrado.");
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
