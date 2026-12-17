package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.StoreSettings;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.*;

class StoreHandlerTest {
    HttpServer server;
    HttpClient client;
    String base;

    @BeforeEach
    void setup() throws Exception {
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/api/store", new StoreHandler(StoreSettings.load()));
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
    void publicStoreInformationOmitsUnsetLinks() throws Exception {
        var response = send("/api/store", "GET");
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"name\":\"Casa das Molduras\""));
        assertTrue(response.body().contains("Posso retirar na loja?"));
        assertFalse(response.body().contains("whatsappUrl"));
        assertTrue(response.body().contains("\"demo\":true"));
        assertFalse(response.body().contains("legalName"));
        assertEquals(
                "application/json; charset=UTF-8",
                response.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(
                "nosniff",
                response.headers().firstValue("X-Content-Type-Options").orElseThrow());
    }

    @Test
    void onlyGetOnExactPath() throws Exception {
        assertEquals(405, send("/api/store", "POST").statusCode());
        assertEquals(404, send("/api/store/faq", "GET").statusCode());
    }
}
