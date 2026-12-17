package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.service.AuthenticationService;
import br.com.casadasmolduras.storage.ProductPhotos;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProductPhotoHandlerTest {
    static final String ADMIN = SessionTokens.create(), CUSTOMER = SessionTokens.create();

    @TempDir
    Path root;

    HttpServer server;
    HttpClient client;
    String base;

    @BeforeEach
    void setup() throws Exception {
        var auth =
                new AuthenticationService(
                        new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC()) {
                    @Override
                    public RegisteredUser currentUser(String token) {
                        if (ADMIN.equals(token)) return new RegisteredUser(1, "Loja", "loja@exemplo.test", "ADMIN");
                        if (CUSTOMER.equals(token))
                            return new RegisteredUser(2, "Cliente", "cliente@exemplo.test", "CUSTOMER");
                        throw new AuthenticationException();
                    }
                };
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        var photos = new ProductPhotos(root);
        server.createContext(
                "/api/admin/uploads",
                new ProductPhotoHandler(photos, new SessionGuard(auth, new AuthSettings(base, false))));
        server.createContext("/uploads", new UploadedFileHandler(photos));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    static byte[] jpeg() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB), "jpg", output);
        return output.toByteArray();
    }

    HttpResponse<String> upload(String token, String type, byte[] body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + "/api/admin/uploads/products"))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", type);
        if (token != null)
            request.header("Cookie", "casa_session=" + token).header("X-CSRF-Token", SessionTokens.csrfToken(token));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void adminUploadsAndTheSiteServesThePhoto() throws Exception {
        var response = upload(ADMIN, "image/jpeg", jpeg());
        assertEquals(201, response.statusCode());
        String url = JsonParser.parseString(response.body())
                .getAsJsonObject()
                .get("imageUrl")
                .getAsString();
        var photo = client.send(
                HttpRequest.newBuilder(URI.create(base + url)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, photo.statusCode());
        assertEquals("image/jpeg", photo.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(
                "nosniff", photo.headers().firstValue("X-Content-Type-Options").orElseThrow());
        assertNotNull(ImageIO.read(new ByteArrayInputStream(photo.body())));
        assertEquals(
                405,
                client.send(
                                HttpRequest.newBuilder(URI.create(base + url))
                                        .DELETE()
                                        .build(),
                                HttpResponse.BodyHandlers.discarding())
                        .statusCode());
    }

    @Test
    void onlyAdminsWithCsrfSendJpegsUpTo900Kb() throws Exception {
        assertEquals(401, upload(null, "image/jpeg", jpeg()).statusCode());
        assertEquals(403, upload(CUSTOMER, "image/jpeg", jpeg()).statusCode());
        assertEquals(
                403,
                client.send(
                                HttpRequest.newBuilder(URI.create(base + "/api/admin/uploads/products"))
                                        .POST(HttpRequest.BodyPublishers.ofByteArray(jpeg()))
                                        .header("Content-Type", "image/jpeg")
                                        .header("Cookie", "casa_session=" + ADMIN)
                                        .build(),
                                HttpResponse.BodyHandlers.discarding())
                        .statusCode());
        assertEquals(415, upload(ADMIN, "image/png", jpeg()).statusCode());
        assertEquals(
                413,
                upload(ADMIN, "image/jpeg", new byte[ProductPhotos.MAX_BYTES + 1])
                        .statusCode());
        assertEquals(400, upload(ADMIN, "image/jpeg", "<svg/>".getBytes()).statusCode());
    }

    @Test
    void unknownFilesAreNotFound() throws Exception {
        for (String path : new String[] {
            "/uploads/products/../../etc/passwd",
            "/uploads/products/x.jpg",
            "/uploads/outra/00000000-0000-0000-0000-000000000000.jpg",
            "/uploads/products/00000000-0000-0000-0000-000000000000.jpg?x=1"
        })
            assertEquals(
                    404,
                    client.send(
                                    HttpRequest.newBuilder(URI.create(base + path))
                                            .build(),
                                    HttpResponse.BodyHandlers.discarding())
                            .statusCode(),
                    path);
    }
}
