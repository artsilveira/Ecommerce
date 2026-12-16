package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.config.StoreSettings;
import br.com.casadasmolduras.http.JsonResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.util.Map;

public class StoreHandler implements HttpHandler {
    private final StoreSettings settings;

    public StoreHandler(StoreSettings settings) {
        this.settings = settings;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestURI().getPath().equals("/api/store")) {
                JsonResponse.send(exchange, 404, Map.of("error", "NOT_FOUND", "message", "Recurso não encontrado."));
                return;
            }
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.getResponseHeaders().set("Allow", "GET");
                JsonResponse.send(
                        exchange, 405, Map.of("error", "METHOD_NOT_ALLOWED", "message", "Método não permitido."));
                return;
            }
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            JsonResponse.send(exchange, 200, settings);
        }
    }
}
