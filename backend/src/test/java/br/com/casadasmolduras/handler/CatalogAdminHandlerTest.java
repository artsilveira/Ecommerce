package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.exception.*;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.model.AdminCatalog.*;
import br.com.casadasmolduras.model.CatalogForms.*;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.*;
import br.com.casadasmolduras.security.*;
import br.com.casadasmolduras.service.*;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CatalogAdminHandlerTest {
    static final String TOKEN = SessionTokens.create();
    static final String PRODUCT =
            "{\"categoryId\":2,\"name\":\" Moldura Lisboa \",\"slug\":\"moldura-lisboa\",\"description\":\"Madeira maciça.\\r\\nCom vidro.\",\"material\":\"Pinus\",\"featured\":true}";
    static final String VARIANT =
            "{\"sku\":\"LISBOA-30X40\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40.5,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}";

    static class Auth extends AuthenticationService {
        String role = "ADMIN";

        Auth() {
            super(new UserRepository(), new SessionRepository(), new PasswordHasher(), Clock.systemUTC());
        }

        @Override
        public RegisteredUser currentUser(String token) {
            if (!TOKEN.equals(token)) throw new AuthenticationException();
            return new RegisteredUser(7, "Loja", "loja@exemplo.test", role);
        }
    }

    static class Catalog extends CatalogAdminRepository {
        int calls;
        Filter filter;
        ProductForm product;
        NewVariant variant;
        VariantForm update;
        ImageForm image;
        CategoryForm category;
        UUID key;
        long actor;
        Boolean up;
        boolean fail;

        Product detail() {
            return new Product(
                    4,
                    2,
                    "Molduras",
                    true,
                    "Moldura Lisboa",
                    "moldura-lisboa",
                    "Texto.",
                    "Pinus",
                    false,
                    false,
                    List.of(),
                    List.of());
        }

        @Override
        public List<CategoryItem> categories() {
            calls++;
            return List.of(new CategoryItem(2, "Molduras", "molduras", true, 3));
        }

        @Override
        public CategoryItem createCategory(CategoryForm form) {
            calls++;
            category = form;
            return new CategoryItem(9, form.name(), form.slug(), form.active(), 0);
        }

        @Override
        public CategoryItem updateCategory(long id, CategoryForm form) {
            calls++;
            category = form;
            return new CategoryItem(id, form.name(), form.slug(), form.active(), 0);
        }

        @Override
        public ProductList products(Filter filter) throws SQLException {
            calls++;
            this.filter = filter;
            if (fail) throw new SQLException("SQL_SECRET", "08006");
            return new ProductList(List.of(), filter.page(), 20, false);
        }

        @Override
        public Product product(long id) {
            calls++;
            return detail();
        }

        @Override
        public Product createProduct(ProductForm form) {
            calls++;
            product = form;
            return detail();
        }

        @Override
        public Product updateProduct(long id, ProductForm form) {
            calls++;
            product = form;
            return detail();
        }

        @Override
        public Result createVariant(long actorId, long productId, UUID key, NewVariant request) {
            calls++;
            actor = actorId;
            this.key = key;
            variant = request;
            return new Result(detail(), false);
        }

        @Override
        public Product updateVariant(long id, VariantForm form) {
            calls++;
            update = form;
            return detail();
        }

        @Override
        public Product addImage(long id, ImageForm form) {
            calls++;
            image = form;
            return detail();
        }

        @Override
        public Product moveImage(long id, boolean up) {
            calls++;
            this.up = up;
            return detail();
        }

        @Override
        public Product deleteImage(long id) {
            calls++;
            return detail();
        }
    }

    HttpServer server;
    HttpClient client;
    String base;
    Catalog catalog;
    Auth auth;

    @BeforeEach
    void setup() throws Exception {
        auth = new Auth();
        catalog = new Catalog();
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/api/admin/catalog",
                new CatalogAdminHandler(catalog, new SessionGuard(auth, new AuthSettings(base, false))));
        server.start();
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    HttpResponse<String> send(String path, String method, String body, boolean csrf, String... headers)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + "/api/admin/catalog" + path))
                .header("Content-Type", "application/json")
                .header("Cookie", "casa_session=" + TOKEN);
        if (csrf) builder.header("X-CSRF-Token", SessionTokens.csrfToken(TOKEN));
        if (headers.length > 0) builder.headers(headers);
        return client.send(
                builder.method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void adminCreatesDraftProductWithNormalizedText() throws Exception {
        var response = send("/products", "POST", PRODUCT, true);
        assertEquals(201, response.statusCode());
        assertEquals(
                "/api/admin/catalog/products/4",
                response.headers().firstValue("Location").orElseThrow());
        assertEquals("Moldura Lisboa", catalog.product.name());
        assertEquals("Madeira maciça.\nCom vidro.", catalog.product.description());
        assertFalse(catalog.product.active());
        assertTrue(catalog.product.featured());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(403, send("/products", "POST", PRODUCT, false).statusCode());
        assertEquals(
                400,
                send("/products", "POST", PRODUCT.replace("}", ",\"active\":true}"), true)
                        .statusCode());
        assertEquals(1, catalog.calls);
    }

    @Test
    void customerAndAnonymousAreRejected() throws Exception {
        auth.role = "CUSTOMER";
        var response = send("/products", "GET", null, false);
        assertEquals(403, response.statusCode());
        assertTrue(response.body().contains("ADMIN_REQUIRED"));
        var anonymous = client.send(
                HttpRequest.newBuilder(URI.create(base + "/api/admin/catalog/categories"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, anonymous.statusCode());
        assertEquals(0, catalog.calls);
    }

    @Test
    void listAcceptsOnlyKnownFilters() throws Exception {
        assertEquals(
                200,
                send("/products?page=2&q=%20lisboa%20&categoryId=3&status=INACTIVE", "GET", null, false)
                        .statusCode());
        assertEquals(new Filter(2, "lisboa", 3L, false), catalog.filter);
        for (String query : List.of(
                "page=0",
                "status=DRAFT",
                "categoryId=abc",
                "q=",
                "page=1&page=2",
                "sort=price",
                "q=" + "a".repeat(161)))
            assertEquals(400, send("/products?" + query, "GET", null, false).statusCode(), query);
        assertEquals(400, send("/products/4?x=1", "GET", null, false).statusCode());
        assertEquals(1, catalog.calls);
    }

    @Test
    void variantRequiresKeyAndTypedNumbers() throws Exception {
        String key = UUID.randomUUID().toString();
        var response = send("/products/4/variants", "POST", VARIANT, true, "Idempotency-Key", key);
        assertEquals(201, response.statusCode());
        assertEquals(UUID.fromString(key), catalog.key);
        assertEquals(7L, catalog.actor);
        assertEquals(new BigDecimal("40.50"), catalog.variant.form().heightCm());
        assertEquals(new BigDecimal("89.90"), catalog.variant.form().price());
        assertEquals(5, catalog.variant.initialStock());
        assertEquals(400, send("/products/4/variants", "POST", VARIANT, true).statusCode());
        assertEquals(1, catalog.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"sku\":\"lisboa\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":-1,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":1.5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":0,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.999,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"SIDE\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":\"30\",\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":\"true\"}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9}",
                "{\"sku\":\"LISBOA\",\"initialStock\":5,\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"INTERNAL\",\"finish\":\"Natural\",\"price\":89.9,\"active\":true,\"stockQuantity\":9}"
            })
    void invalidVariantsAreRejected(String body) throws Exception {
        var response = send(
                "/products/4/variants",
                "POST",
                body,
                true,
                "Idempotency-Key",
                UUID.randomUUID().toString());
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("INVALID_VARIANT"));
        assertEquals(0, catalog.calls);
    }

    @Test
    void variantUpdateDoesNotAcceptSkuOrStock() throws Exception {
        String body =
                "{\"widthCm\":30,\"heightCm\":40,\"measurementReference\":\"EXTERNAL\",\"finish\":\"Preto\",\"price\":120,\"active\":false}";
        assertEquals(200, send("/variants/8", "PUT", body, true).statusCode());
        assertFalse(catalog.update.active());
        assertEquals("EXTERNAL", catalog.update.measurementReference());
        assertEquals(
                400,
                send("/variants/8", "PUT", body.replace("}", ",\"sku\":\"X\"}"), true)
                        .statusCode());
        assertEquals(405, send("/variants/8", "POST", body, true).statusCode());
        assertEquals(1, catalog.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "javascript:alert(1)",
                "//exemplo.test/a.webp",
                "http://exemplo.test/a.webp",
                "/images/a b.webp",
                "images/a.webp",
                "https://exemplo.test/\"a.webp"
            })
    void unsafeImageAddressesAreRejected(String url) throws Exception {
        var response = send(
                "/products/4/images",
                "POST",
                "{\"imageUrl\":\"" + url.replace("\"", "\\\"") + "\",\"altText\":\"Frente\"}",
                true);
        assertEquals(400, response.statusCode(), url);
        assertEquals(0, catalog.calls);
    }

    @Test
    void imagesAreAddedMovedAndRemoved() throws Exception {
        assertEquals(
                201,
                send(
                                "/products/4/images",
                                "POST",
                                "{\"imageUrl\":\" /images/lisboa.webp \",\"altText\":\"Moldura de frente\"}",
                                true)
                        .statusCode());
        assertEquals("/images/lisboa.webp", catalog.image.imageUrl());
        assertEquals(
                201,
                send(
                                "/products/4/images",
                                "POST",
                                "{\"imageUrl\":\"https://exemplo.test/lisboa.webp\",\"altText\":\"Lado\"}",
                                true)
                        .statusCode());
        assertEquals(200, send("/images/3/move-up", "POST", null, true).statusCode());
        assertTrue(catalog.up);
        assertEquals(200, send("/images/3/move-down", "POST", null, true).statusCode());
        assertFalse(catalog.up);
        assertEquals(200, send("/images/3", "DELETE", null, true).statusCode());
        assertEquals(403, send("/images/3", "DELETE", null, false).statusCode());
        assertEquals(400, send("/images/3/move-up", "POST", "{}", true).statusCode());
        assertEquals(404, send("/images/3/rotate", "POST", null, true).statusCode());
        assertEquals(5, catalog.calls);
    }

    @Test
    void categoriesAreValidated() throws Exception {
        assertEquals(200, send("/categories", "GET", null, false).statusCode());
        assertEquals(
                201,
                send("/categories", "POST", "{\"name\":\"Quadros\",\"slug\":\"quadros\",\"active\":true}", true)
                        .statusCode());
        assertEquals(
                200,
                send(
                                "/categories/2",
                                "PUT",
                                "{\"name\":\"Quadros\",\"slug\":\"quadros-decorativos\",\"active\":false}",
                                true)
                        .statusCode());
        assertFalse(catalog.category.active());
        for (String body : List.of(
                "{\"name\":\"Quadros\",\"slug\":\"Quadros\",\"active\":true}",
                "{\"name\":\"\",\"slug\":\"quadros\",\"active\":true}",
                "{\"name\":\"Q\",\"slug\":\"quadros--x\",\"active\":true}",
                "{\"name\":\"Q\",\"slug\":\"q\"}"))
            assertEquals(400, send("/categories", "POST", body, true).statusCode(), body);
        assertEquals(400, send("/categories/0", "PUT", "{}", true).statusCode());
        assertEquals(3, catalog.calls);
    }

    @Test
    void databaseFailureDoesNotLeakDetails() throws Exception {
        catalog.fail = true;
        var response = send("/products", "GET", null, false);
        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("SQL_SECRET"));
    }
}
