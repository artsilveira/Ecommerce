package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.PasswordResetException;
import br.com.casadasmolduras.exception.ServerBusyException;
import br.com.casadasmolduras.exception.TooManyAttemptsException;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.model.PasswordResetConfirmation;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.service.PasswordResetService;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public class PasswordResetHandler implements HttpHandler {
    public static final String REQUEST_MESSAGE =
            "Se o email estiver cadastrado, enviaremos um link para redefinir a senha. Confira também a caixa de spam.";
    private static final Logger LOGGER = Logger.getLogger(PasswordResetHandler.class.getName());
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final String REQUEST_PATH = "/api/auth/password-reset/request";
    private static final String CONFIRM_PATH = "/api/auth/password-reset/confirm";
    private final PasswordResetService service;
    private final AuthSettings settings;
    private final AuthThrottle throttle;

    public PasswordResetHandler(PasswordResetService service, AuthSettings settings, AuthThrottle throttle) {
        this.service = service;
        this.settings = settings;
        this.throttle = throttle;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            String path = exchange.getRequestURI().getPath();
            if (!path.equals(REQUEST_PATH) && !path.equals(CONFIRM_PATH)) {
                error(exchange, 404, "NOT_FOUND", "Recurso não encontrado.");
                return;
            }
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.getResponseHeaders().set("Allow", "POST");
                error(exchange, 405, "METHOD_NOT_ALLOWED", "Método não permitido.");
                return;
            }
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && !query.isEmpty()) {
                error(exchange, 400, "INVALID_QUERY", "Redefinição de senha não aceita parâmetros na URL.");
                return;
            }
            if (!validOrigin(exchange)) {
                error(exchange, 403, "FORBIDDEN", "Origem inválida.");
                return;
            }
            try {
                throttle.passwordResetAttempt(exchange);
            } catch (TooManyAttemptsException exception) {
                exchange.getResponseHeaders().set("Retry-After", Long.toString(exception.retryAfterSeconds()));
                error(exchange, 429, "TOO_MANY_ATTEMPTS", exception.getMessage());
                return;
            }
            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            if (contentType == null || !contentType.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
                error(exchange, 415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                error(exchange, 413, "PAYLOAD_TOO_LARGE", "Corpo da requisição excede 16 KiB.");
                return;
            }
            try {
                if (path.equals(REQUEST_PATH)) request(exchange, body);
                else confirm(exchange, body);
            } catch (PasswordResetException exception) {
                error(exchange, 400, exception.code(), exception.getMessage());
            } catch (ServerBusyException exception) {
                exchange.getResponseHeaders().set("Retry-After", "5");
                error(exchange, 503, "SERVER_BUSY", exception.getMessage());
            } catch (SQLException exception) {
                LOGGER.log(Level.SEVERE, "Falha na redefinição de senha. SQLState: {0}", exception.getSQLState());
                error(exchange, 500, "INTERNAL_SERVER_ERROR", "Não foi possível redefinir a senha.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna na redefinição de senha. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(exchange, 500, "INTERNAL_SERVER_ERROR", "Não foi possível redefinir a senha.");
            }
        }
    }

    private void request(HttpExchange exchange, byte[] body) throws IOException {
        String email;
        try {
            email = parse(body, Set.of("email")).get("email").strip().toLowerCase(Locale.ROOT);
            if (email.length() > 254 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
                throw new IllegalArgumentException();
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            error(exchange, 400, "INVALID_PASSWORD_RESET", "Informe somente um email válido em um objeto JSON.");
            return;
        }
        service.request(email);
        JsonResponse.send(exchange, 202, Map.of("message", REQUEST_MESSAGE));
    }

    private void confirm(HttpExchange exchange, byte[] body) throws IOException, SQLException {
        Map<String, String> fields;
        try {
            fields = parse(body, Set.of("token", "password"));
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            error(exchange, 400, "INVALID_PASSWORD_RESET", "Informe somente o token e a nova senha em um objeto JSON.");
            return;
        }
        service.confirm(new PasswordResetConfirmation(fields.get("token"), fields.get("password")));
        exchange.getResponseHeaders()
                .add(
                        "Set-Cookie",
                        AuthHandler.COOKIE_NAME + "=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0"
                                + (settings.secureCookie() ? "; Secure" : ""));
        JsonResponse.send(exchange, 200, Map.of("message", "Senha redefinida. Entre com a nova senha."));
    }

    private static Map<String, String> parse(byte[] body, Set<String> names) throws IOException {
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
                if (!names.contains(name) || fields.containsKey(name) || reader.peek() != JsonToken.STRING) {
                    throw new IllegalArgumentException("Objeto inválido.");
                }
                fields.put(name, reader.nextString());
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != names.size()) {
                throw new IllegalArgumentException("Objeto inválido.");
            }
        }
        return fields;
    }

    private boolean validOrigin(HttpExchange exchange) {
        List<String> origins = exchange.getRequestHeaders().get("Origin");
        return (origins == null || (origins.size() == 1 && origins.getFirst().equals(settings.appOrigin())))
                && !"cross-site".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Sec-Fetch-Site"));
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
