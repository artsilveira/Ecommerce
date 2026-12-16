package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.EmailAlreadyRegisteredException;
import br.com.casadasmolduras.exception.ServerBusyException;
import br.com.casadasmolduras.exception.TooManyAttemptsException;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.model.RegisterRequest;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.CommonPasswords;
import br.com.casadasmolduras.service.RegistrationService;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public class RegisterHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(RegisterHandler.class.getName());
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final Set<String> FIELDS = Set.of("name", "email", "password");
    private final RegistrationService service;
    private final AuthThrottle throttle;

    public RegisterHandler(RegistrationService service, AuthThrottle throttle) {
        this.service = service;
        this.throttle = throttle;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            if (!exchange.getRequestURI().getPath().equals("/api/auth/register")) {
                JsonResponse.error(exchange, 404, "NOT_FOUND", "Recurso não encontrado.");
                return;
            }
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.getResponseHeaders().set("Allow", "POST");
                JsonResponse.error(exchange, 405, "METHOD_NOT_ALLOWED", "Método não permitido.");
                return;
            }
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && !query.isEmpty()) {
                JsonResponse.error(exchange, 400, "INVALID_QUERY", "Cadastro não aceita parâmetros na URL.");
                return;
            }
            try {
                throttle.registrationAttempt(exchange);
            } catch (TooManyAttemptsException exception) {
                exchange.getResponseHeaders().set("Retry-After", Long.toString(exception.retryAfterSeconds()));
                JsonResponse.error(exchange, 429, "TOO_MANY_ATTEMPTS", exception.getMessage());
                return;
            }
            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            if (contentType == null || !contentType.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
                JsonResponse.error(
                        exchange,
                        415,
                        "UNSUPPORTED_MEDIA_TYPE",
                        "Envie um objeto JSON com Content-Type application/json.");
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                JsonResponse.error(exchange, 413, "PAYLOAD_TOO_LARGE", "Corpo da requisição excede 16 KiB.");
                return;
            }

            RegisterRequest request;
            try {
                request = parseRequest(body);
            } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
                JsonResponse.error(
                        exchange,
                        400,
                        "INVALID_REGISTRATION",
                        "Informe somente nome de até 150 caracteres, email válido e senha de 15 a 128 caracteres em um objeto JSON.");
                return;
            }

            if (CommonPasswords.weak(request.password(), request.email(), request.name())) {
                JsonResponse.error(exchange, 400, "WEAK_PASSWORD", CommonPasswords.MESSAGE);
                return;
            }

            RegisteredUser user;
            try {
                user = service.register(request);
            } catch (EmailAlreadyRegisteredException exception) {
                JsonResponse.error(exchange, 409, "EMAIL_ALREADY_REGISTERED", "Email já cadastrado.");
                return;
            } catch (ServerBusyException exception) {
                exchange.getResponseHeaders().set("Retry-After", "5");
                JsonResponse.error(exchange, 503, "SERVER_BUSY", exception.getMessage());
                return;
            } catch (SQLException exception) {
                LOGGER.log(Level.SEVERE, "Falha no cadastro de cliente. SQLState: {0}", exception.getSQLState());
                JsonResponse.error(exchange, 500, "INTERNAL_SERVER_ERROR", "Não foi possível concluir o cadastro.");
                return;
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna no cadastro de cliente. Tipo: {0}",
                        exception.getClass().getSimpleName());
                JsonResponse.error(exchange, 500, "INTERNAL_SERVER_ERROR", "Não foi possível concluir o cadastro.");
                return;
            }
            JsonResponse.send(exchange, 201, user);
        }
    }

    private static RegisterRequest parseRequest(byte[] body) throws IOException {
        String json = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString();
        Map<String, String> fields = new HashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!FIELDS.contains(name) || fields.containsKey(name) || reader.peek() != JsonToken.STRING) {
                    throw new IllegalArgumentException("Campo desconhecido, repetido ou com tipo inválido.");
                }
                fields.put(name, reader.nextString());
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != FIELDS.size()) {
                throw new IllegalArgumentException("Objeto de cadastro inválido.");
            }
        }
        return new RegisterRequest(fields.get("name"), fields.get("email"), fields.get("password"));
    }
}
