package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.storage.ProductPhotos;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

public class UploadedFileHandler implements HttpHandler {
    private final ProductPhotos photos;

    public UploadedFileHandler(ProductPhotos photos) {
        this.photos = photos;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            String method = exchange.getRequestMethod();
            if (!method.equals("GET") && !method.equals("HEAD")) {
                exchange.getResponseHeaders().set("Allow", "GET, HEAD");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            var file = path.startsWith(ProductPhotos.URL_PREFIX)
                            && exchange.getRequestURI().getRawQuery() == null
                    ? photos.find(path.substring(ProductPhotos.URL_PREFIX.length()))
                    : Optional.<Path>empty();
            if (file.isEmpty()) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "image/jpeg");
            exchange.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable");
            long size = Files.size(file.get());
            if (method.equals("HEAD")) {
                exchange.getResponseHeaders().set("Content-Length", Long.toString(size));
                exchange.sendResponseHeaders(200, -1);
                return;
            }
            exchange.sendResponseHeaders(200, size);
            Files.copy(file.get(), exchange.getResponseBody());
        }
    }
}
