package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.exception.TooManyAttemptsException;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.RequestBody;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.TwoFactorRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.Totp;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

public class TwoFactorHandler extends ApiHandler {
    private static final String BASE = "/api/auth/two-factor";
    private final TwoFactorRepository repository;
    private final SessionGuard guard;
    private final AuthThrottle throttle;
    private final Clock clock;

    public TwoFactorHandler(TwoFactorRepository repository, SessionGuard guard, AuthThrottle throttle, Clock clock) {
        super("na verificação em duas etapas", "Não foi possível concluir. Tente novamente.");
        this.repository = repository;
        this.guard = guard;
        this.throttle = throttle;
        this.clock = clock;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null && !query.isEmpty())
            throw new ApiException(400, "INVALID_QUERY", "Verificação em duas etapas não aceita parâmetros na URL.");
        switch (path) {
            case BASE -> {
                Methods.require(exchange, "GET");
                RegisteredUser user = guard.requireAdmin(exchange, false);
                JsonResponse.send(exchange, 200, Map.of("enabled", status(user).enabled()));
            }
            case BASE + "/setup" -> {
                Methods.require(exchange, "POST");
                RegisteredUser user = guard.requireAdmin(exchange, true);
                RequestBody.requireEmpty(exchange, "Envie o pedido sem corpo.");
                if (status(user).enabled()) throw alreadyEnabled();
                String secret = Totp.newSecret();
                if (!repository.prepare(user.id(), secret)) throw alreadyEnabled();
                JsonResponse.send(exchange, 200, Map.of("secret", secret, "uri", Totp.uri(secret, user.email())));
            }
            case BASE + "/enable" -> {
                Methods.require(exchange, "POST");
                RegisteredUser user = guard.requireAdmin(exchange, true);
                attempt(exchange);
                String code = code(exchange);
                var status = status(user);
                if (status.enabled()) throw alreadyEnabled();
                if (status.secret() == null)
                    throw new ApiException(409, "TWO_FACTOR_NOT_PREPARED", "Comece de novo pelo botão Ativar.");
                OptionalLong step = Totp.matchingStep(status.secret(), code, clock.instant());
                if (step.isEmpty() || !repository.enable(user.id(), status.secret(), step.getAsLong()))
                    throw wrongCode();
                JsonResponse.send(exchange, 200, Map.of("enabled", true));
            }
            case BASE + "/disable" -> {
                Methods.require(exchange, "POST");
                RegisteredUser user = guard.requireAdmin(exchange, true);
                attempt(exchange);
                String code = code(exchange);
                var status = status(user);
                if (!status.enabled())
                    throw new ApiException(
                            409, "TWO_FACTOR_NOT_ENABLED", "A verificação em duas etapas já está desligada.");
                OptionalLong step = Totp.matchingStep(status.secret(), code, clock.instant());
                if (step.isEmpty()
                        || !repository.useStep(user.id(), step.getAsLong())
                        || !repository.disable(user.id())) throw wrongCode();
                JsonResponse.send(exchange, 200, Map.of("enabled", false));
            }
            default -> throw ApiException.notFound();
        }
    }

    private TwoFactorRepository.Status status(RegisteredUser user) throws SQLException {
        return repository.status(user.id()).orElseThrow(ApiException::notFound);
    }

    private void attempt(HttpExchange exchange) {
        try {
            throttle.passwordResetAttempt(exchange);
        } catch (TooManyAttemptsException exception) {
            exchange.getResponseHeaders().set("Retry-After", Long.toString(exception.retryAfterSeconds()));
            throw new ApiException(429, "TOO_MANY_ATTEMPTS", exception.getMessage());
        }
    }

    private static String code(HttpExchange exchange) throws IOException {
        try {
            String code = RequestBody.strings(exchange, 1024, Set.of("code")).get("code");
            if (!Totp.validCode(code)) throw new IllegalArgumentException();
            return code;
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            throw new ApiException(400, "INVALID_TWO_FACTOR_CODE", "Digite os 6 números do aplicativo.");
        }
    }

    private static ApiException wrongCode() {
        return new ApiException(
                400,
                "INVALID_TWO_FACTOR_CODE",
                "Código incorreto ou já usado. Confira o aplicativo e digite o código que aparece agora.");
    }

    private static ApiException alreadyEnabled() {
        return new ApiException(409, "TWO_FACTOR_ALREADY_ENABLED", "A verificação em duas etapas já está ligada.");
    }
}
