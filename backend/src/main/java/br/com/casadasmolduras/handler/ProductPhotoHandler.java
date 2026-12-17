package br.com.casadasmolduras.handler;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.http.ApiHandler;
import br.com.casadasmolduras.http.JsonResponse;
import br.com.casadasmolduras.http.Methods;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.storage.ProductPhotos;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.SQLException;
import java.util.Map;

public class ProductPhotoHandler extends ApiHandler {
    private static final String PATH = "/api/admin/uploads/products";
    private final ProductPhotos photos;
    private final SessionGuard guard;

    public ProductPhotoHandler(ProductPhotos photos, SessionGuard guard) {
        super("no envio de foto", "Não foi possível salvar a foto. Tente novamente.");
        this.photos = photos;
        this.guard = guard;
    }

    @Override
    protected void dispatch(HttpExchange exchange) throws IOException, SQLException {
        if (!exchange.getRequestURI().getPath().equals(PATH)) throw ApiException.notFound();
        Methods.require(exchange, "POST");
        guard.requireAdmin(exchange, true);
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null && !query.isEmpty())
            throw new ApiException(400, "INVALID_QUERY", "Envio de foto não aceita parâmetros na URL.");
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("image/jpeg"))
            throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie a foto como image/jpeg.");
        byte[] body = exchange.getRequestBody().readNBytes(ProductPhotos.MAX_BYTES + 1);
        if (body.length > ProductPhotos.MAX_BYTES)
            throw new ApiException(413, "PAYLOAD_TOO_LARGE", "A foto passou de 900 KB.");
        String url;
        try {
            url = photos.store(body);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        JsonResponse.send(exchange, 201, Map.of("imageUrl", url));
    }
}
