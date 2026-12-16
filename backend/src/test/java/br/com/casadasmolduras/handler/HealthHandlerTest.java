package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.*;

class HealthHandlerTest {
    HttpServer server;
    HttpClient client;
    String base;
    boolean database;

    @BeforeEach
    void setup() throws Exception {
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/health", new HealthHandler(() -> database));
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(base + path))
                        .method(method, HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void reportsDatabaseAvailability() throws Exception {
        database = true;
        var up = send("/health", "GET");
        assertEquals(200, up.statusCode());
        assertEquals("OK", up.body());
        assertEquals(
                "nosniff", up.headers().firstValue("X-Content-Type-Options").orElseThrow());
        database = false;
        var down = send("/health", "GET");
        assertEquals(503, down.statusCode());
        assertEquals("DATABASE_UNAVAILABLE", down.body());
    }

    @Test
    void onlyGetOnExactPath() throws Exception {
        assertEquals(405, send("/health", "POST").statusCode());
        assertEquals(404, send("/health/db", "GET").statusCode());
    }
}
