package br.com.casadasmolduras.http;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;

public abstract class ApiHandler implements HttpHandler {
    private final Logger logger = Logger.getLogger(getClass().getName());
    private final String area;
    private final String failureMessage;

    protected ApiHandler(String area, String failureMessage) {
        this.area = area;
        this.failureMessage = failureMessage;
    }

    protected abstract void dispatch(HttpExchange exchange) throws IOException, SQLException;

    @Override
    public final void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            try {
                dispatch(exchange);
            } catch (AuthenticationException exception) {
                JsonResponse.error(exchange, 401, "UNAUTHORIZED", "Entre na sua conta para continuar.");
            } catch (ForbiddenRequestException exception) {
                JsonResponse.error(exchange, 403, "FORBIDDEN", "Origem ou token CSRF inválido. Atualize sua sessão.");
            } catch (ApiException exception) {
                JsonResponse.error(exchange, exception.status(), exception.code(), exception.getMessage());
            } catch (SQLException exception) {
                logger.log(Level.SEVERE, "Falha " + area + ". SQLState: {0}", exception.getSQLState());
                JsonResponse.error(exchange, 500, "INTERNAL_SERVER_ERROR", failureMessage);
            } catch (RuntimeException exception) {
                logger.log(
                        Level.SEVERE,
                        "Falha interna " + area + ". Tipo: {0}",
                        exception.getClass().getSimpleName());
                JsonResponse.error(exchange, 500, "INTERNAL_SERVER_ERROR", failureMessage);
            }
        }
    }
}
