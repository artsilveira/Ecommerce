package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.exception.TooManyAttemptsException;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.service.EmailVerificationService;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.Map;

public class EmailVerificationHandler extends ApiHandler {
    private static final String CONFIRM_PATH = "/api/auth/email-verification/confirm";
    private static final String RESEND_PATH = "/api/auth/email-verification/resend";
    private final EmailVerificationService service;
    private final SessionGuard guard;
    private final AuthSettings settings;
    private final AuthThrottle throttle;

    public EmailVerificationHandler(
            EmailVerificationService service, SessionGuard guard, AuthSettings settings, AuthThrottle throttle) {
        super("na confirmação de email", "Não foi possível confirmar o email. Tente novamente.");
        this.service = service;
        this.guard = guard;
        this.settings = settings;
        this.throttle = throttle;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        if (!path.equals(CONFIRM_PATH) && !path.equals(RESEND_PATH)) throw ApiException.notFound();
        Methods.require(exchange, "POST");
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null && !query.isEmpty())
            throw new ApiException(400, "INVALID_QUERY", "Confirmação de email não aceita parâmetros na URL.");
        if (path.equals(RESEND_PATH)) {
            var user = guard.requireUser(exchange, true);
            RequestBody.requireEmpty(exchange, "Envie o pedido sem corpo.");
            service.resend(user);
            JsonResponse.send(exchange, 202, Map.of("email", user.email()));
            return;
        }
        SessionGuard.checkOrigin(exchange, settings);
        try {
            throttle.passwordResetAttempt(exchange);
        } catch (TooManyAttemptsException exception) {
            exchange.getResponseHeaders().set("Retry-After", Long.toString(exception.retryAfterSeconds()));
            throw new ApiException(429, "TOO_MANY_ATTEMPTS", exception.getMessage());
        }
        service.confirm(token(exchange));
        JsonResponse.send(exchange, 200, Map.of("confirmed", true));
    }

    static String token(HttpExchange exchange) throws IOException {
        try {
            String json = RequestBody.json(exchange, 1024);
            String token = null;
            try (JsonReader reader = new JsonReader(new StringReader(json))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!reader.nextName().equals("token") || token != null || reader.peek() != JsonToken.STRING)
                        throw new IllegalArgumentException();
                    token = reader.nextString();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || token == null) throw new IllegalArgumentException();
            }
            return token;
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new ApiException(400, "INVALID_CONFIRMATION_TOKEN", EmailVerificationService.INVALID_TOKEN_MESSAGE);
        }
    }
}
