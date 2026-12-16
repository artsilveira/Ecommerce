package br.com.casadasmolduras.http;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
import com.sun.net.httpserver.HttpExchange;
import java.sql.SQLException;
import java.util.List;

public final class SessionGuard {
    private final AuthenticationService auth;
    private final AuthSettings settings;

    public SessionGuard(AuthenticationService auth, AuthSettings settings) {
        this.auth = auth;
        this.settings = settings;
    }

    public RegisteredUser requireAdmin(HttpExchange exchange, boolean mutation) throws SQLException {
        RegisteredUser user = requireUser(exchange, mutation);
        if (!"ADMIN".equals(user.role()))
            throw new br.com.casadasmolduras.exception.CheckoutException(
                    403, "ADMIN_REQUIRED", "Acesso restrito à administração.");
        return user;
    }

    public RegisteredUser requireUser(HttpExchange exchange, boolean mutation) throws SQLException {
        List<String> origins = exchange.getRequestHeaders().get("Origin");
        if ((origins != null && (origins.size() != 1 || !origins.getFirst().equals(settings.appOrigin())))
                || "cross-site".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Sec-Fetch-Site")))
            throw new ForbiddenRequestException();
        String token = null;
        for (String header : exchange.getRequestHeaders().getOrDefault("Cookie", List.of()))
            for (String part : header.split(";")) {
                String[] pair = part.strip().split("=", 2);
                if (pair[0].equals("casa_session")) {
                    if (pair.length != 2 || token != null || !SessionTokens.isValid(pair[1]))
                        throw new AuthenticationException();
                    token = pair[1];
                }
            }
        RegisteredUser user = auth.currentUser(token);
        if (mutation
                && (!SessionTokens.validCsrf(token, exchange.getRequestHeaders().getFirst("X-CSRF-Token"))
                        || exchange.getRequestHeaders()
                                        .getOrDefault("X-CSRF-Token", List.of())
                                        .size()
                                != 1)) throw new ForbiddenRequestException();
        return user;
    }
}
