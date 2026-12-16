package br.com.casadasmolduras.http;

import br.com.casadasmolduras.exception.ApiException;
import com.sun.net.httpserver.HttpExchange;
import java.util.List;

public final class Methods {
    private Methods() {}

    public static void require(HttpExchange exchange, String... allowed) {
        if (!List.of(allowed).contains(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", String.join(", ", allowed));
            throw new ApiException(405, "METHOD_NOT_ALLOWED", "Método não permitido.");
        }
    }
}
