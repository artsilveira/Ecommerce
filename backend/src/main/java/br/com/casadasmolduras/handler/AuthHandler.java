package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import br.com.casadasmolduras.exception.ServerBusyException;
import br.com.casadasmolduras.exception.TooManyAttemptsException;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.model.LoginRequest;
import br.com.casadasmolduras.model.LoginResult;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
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
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AuthHandler implements HttpHandler {
    public static final String COOKIE_NAME = "casa_session";
    private static final Logger LOGGER = Logger.getLogger(AuthHandler.class.getName());
    private final AuthenticationService service;
    private final AuthSettings settings;
    private final AuthThrottle throttle;

    public AuthHandler(AuthenticationService service, AuthSettings settings, AuthThrottle throttle) {
        this.service = service;
        this.settings = settings;
        this.throttle = throttle;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            String path = exchange.getRequestURI().getPath();
            if (!Set.of("/api/auth/login", "/api/auth/me", "/api/auth/logout").contains(path)) {
                error(exchange, 404, "NOT_FOUND", "Recurso não encontrado.");
                return;
            }
            String expectedMethod = path.equals("/api/auth/me") ? "GET" : "POST";
            if (!expectedMethod.equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", expectedMethod);
                error(exchange, 405, "METHOD_NOT_ALLOWED", "Método não permitido.");
                return;
            }
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && !query.isEmpty()) {
                error(exchange, 400, "INVALID_QUERY", "Autenticação não aceita parâmetros na URL.");
                return;
            }

            try {
                validateOrigin(exchange);
                if (path.equals("/api/auth/login")) {
                    login(exchange);
                } else if (path.equals("/api/auth/me")) {
                    String token = readToken(exchange);
                    var user = service.currentUser(token);
                    JsonResponse.send(exchange, 200, Map.of("user", user, "csrfToken", SessionTokens.csrfToken(token)));
                } else {
                    service.logout(
                            readToken(exchange), exchange.getRequestHeaders().getFirst("X-CSRF-Token"));
                    exchange.getResponseHeaders().add("Set-Cookie", cookie("", 0));
                    exchange.sendResponseHeaders(204, -1);
                }
            } catch (AuthenticationException exception) {
                error(exchange, 401, "UNAUTHORIZED", "Email ou senha inválidos, ou sessão indisponível.");
            } catch (ForbiddenRequestException exception) {
                error(exchange, 403, "FORBIDDEN", "Origem ou token CSRF inválido.");
            } catch (TooManyAttemptsException exception) {
                exchange.getResponseHeaders().set("Retry-After", Long.toString(exception.retryAfterSeconds()));
                error(exchange, 429, "TOO_MANY_ATTEMPTS", exception.getMessage());
            } catch (ServerBusyException exception) {
                exchange.getResponseHeaders().set("Retry-After", "5");
                error(exchange, 503, "SERVER_BUSY", exception.getMessage());
            } catch (SQLException exception) {
                LOGGER.log(Level.SEVERE, "Falha na autenticação. SQLState: {0}", exception.getSQLState());
                error(exchange, 500, "INTERNAL_SERVER_ERROR", "Não foi possível concluir a autenticação.");
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha interna na autenticação. Tipo: {0}",
                        exception.getClass().getSimpleName());
                error(exchange, 500, "INTERNAL_SERVER_ERROR", "Não foi possível concluir a autenticação.");
            }
        }
    }

    private void login(HttpExchange exchange) throws IOException, SQLException {
        throttle.loginAttempt(exchange);
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
            error(exchange, 415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
            return;
        }
        byte[] bytes = exchange.getRequestBody().readNBytes(16385);
        if (bytes.length > 16384) {
            error(exchange, 413, "PAYLOAD_TOO_LARGE", "Corpo da requisição excede 16 KiB.");
            return;
        }
        LoginRequest request;
        try {
            request = parseLogin(bytes);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            error(exchange, 400, "INVALID_LOGIN", "Informe somente email e senha válidos em um objeto JSON.");
            return;
        }
        throttle.loginAllowedFor(request.email());
        LoginResult result;
        try {
            result = service.login(request, readToken(exchange));
        } catch (AuthenticationException exception) {
            throttle.loginFailed(request.email());
            throw exception;
        }
        throttle.loginSucceeded(request.email());
        exchange.getResponseHeaders()
                .add("Set-Cookie", cookie(result.token(), AuthenticationService.SESSION_DURATION.toSeconds()));
        JsonResponse.send(
                exchange, 200, Map.of("user", result.user(), "csrfToken", SessionTokens.csrfToken(result.token())));
    }

    private static LoginRequest parseLogin(byte[] bytes) throws IOException {
        String json = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        Map<String, String> fields = new HashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if ((!name.equals("email") && !name.equals("password"))
                        || fields.containsKey(name)
                        || reader.peek() != JsonToken.STRING) {
                    throw new IllegalArgumentException("Objeto inválido.");
                }
                fields.put(name, reader.nextString());
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || fields.size() != 2) {
                throw new IllegalArgumentException("Objeto inválido.");
            }
        }
        return new LoginRequest(fields.get("email"), fields.get("password"));
    }

    private String cookie(String value, long maxAge) {
        return COOKIE_NAME + "=" + value + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=" + maxAge
                + (settings.secureCookie() ? "; Secure" : "");
    }

    private void validateOrigin(HttpExchange exchange) {
        List<String> origins = exchange.getRequestHeaders().get("Origin");
        if ((origins != null && (origins.size() != 1 || !origins.getFirst().equals(settings.appOrigin())))
                || "cross-site".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Sec-Fetch-Site"))) {
            throw new ForbiddenRequestException();
        }
    }

    private String readToken(HttpExchange exchange) {
        String token = null;
        for (String header : exchange.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (String part : header.split(";")) {
                String[] pair = part.strip().split("=", 2);
                if (pair[0].equals(COOKIE_NAME)) {
                    if (pair.length != 2 || token != null || !SessionTokens.isValid(pair[1])) {
                        throw new AuthenticationException();
                    }
                    token = pair[1];
                }
            }
        }
        return token;
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        JsonResponse.send(exchange, status, Map.of("error", code, "message", message));
    }
}
