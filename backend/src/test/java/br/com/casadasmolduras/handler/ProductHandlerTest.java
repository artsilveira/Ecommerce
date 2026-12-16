package br.com.casadasmolduras.handler;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.model.Category;
import br.com.casadasmolduras.model.ProductDetail;
import br.com.casadasmolduras.model.ProductFilter;
import br.com.casadasmolduras.model.ProductPage;
import br.com.casadasmolduras.model.ProductSort;
import br.com.casadasmolduras.model.ProductSummary;
import br.com.casadasmolduras.repository.ProductRepository;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProductHandlerTest {

    private HttpServer server;
    private HttpClient client;
    private StubRepository repository;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        repository = new StubRepository();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/products", new ProductHandler(repository));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void stopServer() {
        try {
            if (client != null) client.close();
        } finally {
            if (server != null) server.stop(0);
        }
    }

    @Test
    void keepsUnfilteredListingAndDefaultPage() throws Exception {
        var response = request("/api/products", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(
                "application/json; charset=UTF-8",
                response.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(1, repository.lastPage);
        assertNull(repository.lastCategory);
        JsonObject body = json(response);
        assertEquals(12, body.get("pageSize").getAsInt());
        assertEquals(1, body.get("page").getAsInt());
        assertFalse(body.get("hasNext").getAsBoolean());
        assertEquals(2, body.getAsJsonArray("items").size());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "category=molduras&page=1",
                "page=1&category=molduras",
                "category=%6Dolduras&page=%31",
                "category=molduras"
            })
    void acceptsCategoryAndPageInAnyOrder(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(200, response.statusCode());
        assertEquals("molduras", repository.lastCategory);
        assertEquals(1, repository.lastPage);
        var items = json(response).getAsJsonArray("items");
        assertEquals(1, items.size());
        assertEquals(
                "molduras",
                items.get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("category")
                        .get("slug")
                        .getAsString());
    }

    @Test
    void forwardsCategoryAndRequestedPageTogether() throws Exception {
        var response = request("/api/products?category=espelhos&page=2", "GET");
        assertEquals(200, response.statusCode());
        assertEquals("espelhos", repository.lastCategory);
        assertEquals(2, repository.lastPage);
        assertTrue(json(response).getAsJsonArray("items").isEmpty());
        assertEquals(2, json(response).get("page").getAsInt());
    }

    @Test
    void unknownCategoryReturnsEmptyPage() throws Exception {
        var response = request("/api/products?category=inexistente", "GET");
        assertEquals(200, response.statusCode());
        assertTrue(json(response).getAsJsonArray("items").isEmpty());
        assertFalse(json(response).get("hasNext").getAsBoolean());
    }

    @Test
    void allowsHyphenatedSlug() throws Exception {
        assertEquals(
                200,
                request("/api/products?category=molduras-decorativas", "GET").statusCode());
        assertEquals("molduras-decorativas", repository.lastCategory);
    }

    @Test
    void validatesSlugLengthAfterDecoding() throws Exception {
        assertEquals(
                200, request("/api/products?category=" + "a".repeat(120), "GET").statusCode());
        int callsBefore = repository.calls;
        assertEquals(
                400, request("/api/products?category=" + "a".repeat(121), "GET").statusCode());
        assertEquals(callsBefore, repository.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "category=",
                "category",
                "category=%20",
                "category=Molduras",
                "category=-molduras",
                "category=molduras-",
                "category=molduras--pretas",
                "category=molduras_pretas",
                "category=molduras%2Fpretas",
                "category=molduras+pretas",
                "category=molduras&category=quadros",
                "category=molduras&%63ategory=quadros",
                "category=molduras&page=1&page=2",
                "category=molduras&foo=bar",
                "category=molduras&",
                "&category=molduras",
                "page=0",
                "page=-1",
                "page=abc",
                "page=1.5",
                "page=",
                "page=2147483648",
                "unknown=value",
                "page=%ZZ",
                "category=x%27%20OR%201%3D1--",
                "category=%252Fmolduras"
            })
    void rejectsInvalidQueriesBeforeDatabaseAccess(String query) throws Exception {
        if (query.equals("page=%ZZ")) query = "page=%25ZZ";
        var response = request("/api/products?" + query, "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_QUERY", json(response).get("error").getAsString());
        assertEquals(0, repository.calls);
    }

    @Test
    void supportsMaximumPageWithoutChangingTheFilter() throws Exception {
        var response = request("/api/products?page=2147483647&category=molduras", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(Integer.MAX_VALUE, repository.lastPage);
        assertEquals("molduras", repository.lastCategory);
    }

    @Test
    void preservesProductDetailAndEmptyImages() throws Exception {
        var response = request("/api/products/1", "GET");
        assertEquals(200, response.statusCode());
        JsonObject body = json(response);
        assertEquals(1, body.get("id").getAsLong());
        assertEquals("Moldura \"Clássica\"", body.get("name").getAsString());
        assertTrue(body.getAsJsonArray("images").isEmpty());
        assertEquals(0, repository.calls);
        assertEquals(1, repository.detailCalls);
    }

    @Test
    void detailStillRejectsQueryParameters() throws Exception {
        var response = request("/api/products/1?category=molduras", "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_QUERY", json(response).get("error").getAsString());
        assertEquals(0, repository.detailCalls);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "abc", "1.", "-1", "9223372036854775808"})
    void invalidDetailIdsReturn400(String id) throws Exception {
        var response = request("/api/products/" + id, "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_PRODUCT_ID", json(response).get("error").getAsString());
        assertEquals(0, repository.detailCalls);
    }

    @Test
    void missingProductReturns404() throws Exception {
        var response = request("/api/products/999999", "GET");
        assertEquals(404, response.statusCode());
        assertEquals("PRODUCT_NOT_FOUND", json(response).get("error").getAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/products/", "/api/products/1/extra", "/api/productsXYZ"})
    void invalidPathsReturn404(String path) throws Exception {
        assertEquals(404, request(path, "GET").statusCode());
        assertEquals(0, repository.calls + repository.detailCalls);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE"})
    void unsupportedMethodsReturn405(String method) throws Exception {
        for (String path : List.of("/api/products?category=molduras", "/api/products/1")) {
            var response = request(path, method);
            assertEquals(405, response.statusCode());
            assertEquals("GET", response.headers().firstValue("Allow").orElseThrow());
        }
        assertEquals(0, repository.calls + repository.detailCalls);
    }

    @Test
    void databaseFailureReturnsGeneric500() throws Exception {
        repository.fail = true;
        var response = request("/api/products?category=molduras", "GET");
        assertEquals(500, response.statusCode());
        assertEquals("INTERNAL_SERVER_ERROR", json(response).get("error").getAsString());
        assertFalse(response.body().contains("DB_DETAIL_SENTINEL"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"moldura", "MOLDURA", "MoLdUrA"})
    void acceptsSearchWithoutCaseRestrictions(String search) throws Exception {
        var response = request("/api/products?q=" + search, "GET");
        assertEquals(200, response.statusCode());
        assertEquals(search, repository.lastSearch);
        var items = json(response).getAsJsonArray("items");
        assertEquals(1, items.size());
        assertEquals(1, items.get(0).getAsJsonObject().get("id").getAsLong());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "q=moldura&category=molduras&page=1",
                "page=1&q=moldura&category=molduras",
                "category=molduras&page=1&q=moldura"
            })
    void combinesSearchCategoryAndPage(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(200, response.statusCode());
        assertEquals("moldura", repository.lastSearch);
        assertEquals("molduras", repository.lastCategory);
        assertEquals(1, repository.lastPage);
        assertEquals(1, json(response).getAsJsonArray("items").size());
    }

    @Test
    void searchCanExcludeEveryProductInCategory() throws Exception {
        var response = request("/api/products?category=espelhos&q=moldura", "GET");
        assertEquals(200, response.statusCode());
        assertTrue(json(response).getAsJsonArray("items").isEmpty());
    }

    @Test
    void keepsPaginationWithSearch() throws Exception {
        var response = request("/api/products?q=moldura&page=2", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(2, repository.lastPage);
        assertEquals("moldura", repository.lastSearch);
        assertTrue(json(response).getAsJsonArray("items").isEmpty());
    }

    @Test
    void decodesUtf8AndTrimsSearchBoundaries() throws Exception {
        var response = request("/api/products?q=++CL%C3%81SSICA%20", "GET");
        assertEquals(200, response.statusCode());
        assertEquals("CLÁSSICA", repository.lastSearch);
        assertEquals(1, json(response).getAsJsonArray("items").size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"%25", "_", "%27%20OR%201%3D1--", "inexistente"})
    void specialCharactersAreAcceptedAsSearchText(String search) throws Exception {
        var response = request("/api/products?q=" + search, "GET");
        assertEquals(200, response.statusCode());
        assertTrue(json(response).getAsJsonArray("items").isEmpty());
        assertEquals(1, repository.calls);
    }

    @Test
    void validatesSearchLengthAfterDecodingAndTrimming() throws Exception {
        assertEquals(200, request("/api/products?q=" + "a".repeat(160), "GET").statusCode());
        int callsBefore = repository.calls;
        assertEquals(400, request("/api/products?q=" + "a".repeat(161), "GET").statusCode());
        assertEquals(callsBefore, repository.calls);
    }

    @ParameterizedTest
    @ValueSource(strings = {"q=", "q", "q=%20", "q=++", "q=x&q=y", "q=x&%71=y", "q=x&unknown=y", "q=x&"})
    void rejectsInvalidSearchBeforeDatabaseAccess(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_QUERY", json(response).get("error").getAsString());
        assertEquals(0, repository.calls);
    }

    @Test
    void detailRejectsSearchParameter() throws Exception {
        var response = request("/api/products/1?q=moldura", "GET");
        assertEquals(400, response.statusCode());
        assertEquals(0, repository.detailCalls);
    }

    @Test
    void defaultsToIdOrdering() throws Exception {
        assertEquals(200, request("/api/products", "GET").statusCode());
        assertEquals(ProductSort.ID, repository.lastSort);
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "price_asc", "price_desc"})
    void forwardsSupportedSortToRepository(String value) throws Exception {
        var response = request("/api/products?sort=" + value, "GET");
        assertEquals(200, response.statusCode());
        ProductSort expected = switch (value) {
            case "id" -> ProductSort.ID;
            case "price_asc" -> ProductSort.PRICE_ASC;
            default -> ProductSort.PRICE_DESC;
        };
        assertEquals(expected, repository.lastSort);
        assertEquals(1, repository.lastPage);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "sort=price_desc&q=moldura&category=molduras&page=2",
                "page=2&category=molduras&q=moldura&sort=price_desc",
                "q=moldura&sort=price_desc&page=2&category=molduras"
            })
    void combinesSortingWithEveryFilter(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(200, response.statusCode());
        assertEquals(ProductSort.PRICE_DESC, repository.lastSort);
        assertEquals("molduras", repository.lastCategory);
        assertEquals("moldura", repository.lastSearch);
        assertEquals(2, repository.lastPage);
    }

    @Test
    void decodesSortValue() throws Exception {
        assertEquals(200, request("/api/products?sort=price%5Fasc", "GET").statusCode());
        assertEquals(ProductSort.PRICE_ASC, repository.lastSort);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "sort=",
                "sort",
                "sort=%20",
                "sort=PRICE_ASC",
                "sort=random",
                "sort=price_asc&sort=price_desc",
                "sort=id&%73ort=price_asc",
                "sort=price_asc%3BDROP%20TABLE%20products",
                "sort=price_desc&unknown=x"
            })
    void rejectsInvalidSortBeforeDatabaseAccess(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_QUERY", json(response).get("error").getAsString());
        assertEquals(0, repository.calls);
    }

    @Test
    void detailRejectsSortParameter() throws Exception {
        assertEquals(400, request("/api/products/1?sort=price_asc", "GET").statusCode());
        assertEquals(0, repository.detailCalls);
    }

    @Test
    void acceptsInclusivePriceBoundaries() throws Exception {
        var response = request("/api/products?minPrice=69.90&maxPrice=69.90", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("69.90"), repository.lastMinPrice);
        assertEquals(new BigDecimal("69.90"), repository.lastMaxPrice);
        assertEquals(1, json(response).getAsJsonArray("items").size());
    }

    @Test
    void acceptsMinimumPriceAlone() throws Exception {
        var response = request("/api/products?minPrice=100", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("100.00"), repository.lastMinPrice);
        assertNull(repository.lastMaxPrice);
        var items = json(response).getAsJsonArray("items");
        assertEquals(1, items.size());
        assertEquals(2, items.get(0).getAsJsonObject().get("id").getAsLong());
    }

    @Test
    void acceptsMaximumPriceAlone() throws Exception {
        var response = request("/api/products?maxPrice=100.0", "GET");
        assertEquals(200, response.statusCode());
        assertNull(repository.lastMinPrice);
        assertEquals(new BigDecimal("100.00"), repository.lastMaxPrice);
        assertEquals(1, json(response).getAsJsonArray("items").size());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "minPrice=50&maxPrice=100&category=molduras&q=moldura&sort=price_desc&page=1",
                "page=1&sort=price_desc&q=moldura&maxPrice=100&category=molduras&minPrice=50"
            })
    void combinesEveryFilterWithPriceRange(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("50.00"), repository.lastMinPrice);
        assertEquals(new BigDecimal("100.00"), repository.lastMaxPrice);
        assertEquals("molduras", repository.lastCategory);
        assertEquals("moldura", repository.lastSearch);
        assertEquals(ProductSort.PRICE_DESC, repository.lastSort);
        assertEquals(1, json(response).getAsJsonArray("items").size());
    }

    @Test
    void acceptsZeroAndMaximumSupportedAmount() throws Exception {
        var response = request("/api/products?minPrice=0&maxPrice=9999999999.99", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("0.00"), repository.lastMinPrice);
        assertEquals(new BigDecimal("9999999999.99"), repository.lastMaxPrice);
        assertEquals(2, json(response).getAsJsonArray("items").size());
    }

    @Test
    void emptyRangeResultsRemainSuccessful() throws Exception {
        var response = request("/api/products?maxPrice=0", "GET");
        assertEquals(200, response.statusCode());
        assertTrue(json(response).getAsJsonArray("items").isEmpty());
        assertFalse(json(response).get("hasNext").getAsBoolean());
    }

    @Test
    void forwardsPriceFilterOnLaterPages() throws Exception {
        var response = request("/api/products?minPrice=50&maxPrice=100&page=2", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(2, repository.lastPage);
        assertEquals(new BigDecimal("50.00"), repository.lastMinPrice);
        assertEquals(new BigDecimal("100.00"), repository.lastMaxPrice);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "minPrice=",
                "maxPrice=",
                "minPrice",
                "minPrice=-1",
                "maxPrice=-0.01",
                "minPrice=50,00",
                "minPrice=1.001",
                "maxPrice=1e2",
                "maxPrice=NaN",
                "minPrice=.50",
                "maxPrice=50.",
                "minPrice=%2B50",
                "minPrice=%2050",
                "maxPrice=10000000000",
                "minPrice=100&maxPrice=50",
                "minPrice=50&minPrice=60",
                "maxPrice=50&%6DaxPrice=60",
                "minPrice=0%20OR%201%3D1",
                "maxPrice=Infinity"
            })
    void rejectsInvalidPriceRangeBeforeDatabaseAccess(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_QUERY", json(response).get("error").getAsString());
        assertEquals(0, repository.calls);
    }

    @Test
    void detailsRejectPriceRange() throws Exception {
        assertEquals(400, request("/api/products/1?minPrice=1", "GET").statusCode());
        assertEquals(0, repository.detailCalls);
    }

    @Test
    void forwardsDimensionsAndFinishTogether() throws Exception {
        var response = request("/api/products?widthCm=20&heightCm=30.0&finish=Preto+fosco", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("20.00"), repository.lastWidth);
        assertEquals(new BigDecimal("30.00"), repository.lastHeight);
        assertEquals("Preto fosco", repository.lastFinish);
    }

    @Test
    void combinesVariantFiltersWithAllExistingFilters() throws Exception {
        var response = request(
                "/api/products?category=molduras&q=essencial&widthCm=20&heightCm=30&finish=Preto+fosco&minPrice=10&maxPrice=100&sort=price_desc&page=2",
                "GET");
        assertEquals(200, response.statusCode());
        assertEquals("molduras", repository.lastCategory);
        assertEquals("essencial", repository.lastSearch);
        assertEquals(new BigDecimal("20.00"), repository.lastWidth);
        assertEquals(new BigDecimal("30.00"), repository.lastHeight);
        assertEquals("Preto fosco", repository.lastFinish);
        assertEquals(new BigDecimal("10.00"), repository.lastMinPrice);
        assertEquals(new BigDecimal("100.00"), repository.lastMaxPrice);
        assertEquals(ProductSort.PRICE_DESC, repository.lastSort);
        assertEquals(2, repository.lastPage);
    }

    @Test
    void leavesUnspecifiedVariantFiltersOpen() throws Exception {
        assertEquals(200, request("/api/products?widthCm=20", "GET").statusCode());
        assertEquals(new BigDecimal("20.00"), repository.lastWidth);
        assertNull(repository.lastHeight);
        assertNull(repository.lastFinish);
    }

    @Test
    void acceptsDimensionLimitsAndUnicodeFinish() throws Exception {
        var response = request("/api/products?widthCm=0.01&heightCm=999999.99&finish=++Dourado+e+marfim++", "GET");
        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("0.01"), repository.lastWidth);
        assertEquals(new BigDecimal("999999.99"), repository.lastHeight);
        assertEquals("Dourado e marfim", repository.lastFinish);
    }

    @Test
    void validatesFinishLength() throws Exception {
        assertEquals(
                200, request("/api/products?finish=" + "a".repeat(120), "GET").statusCode());
        int callsBefore = repository.calls;
        assertEquals(
                400, request("/api/products?finish=" + "a".repeat(121), "GET").statusCode());
        assertEquals(callsBefore, repository.calls);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "widthCm=",
                "heightCm=",
                "finish=",
                "widthCm",
                "heightCm=0",
                "widthCm=0.00",
                "widthCm=-1",
                "heightCm=20,5",
                "widthCm=1.001",
                "heightCm=1000000",
                "widthCm=1e2",
                "heightCm=NaN",
                "widthCm=.5",
                "heightCm=20.",
                "widthCm=%2020",
                "finish=%20",
                "widthCm=20&widthCm=30",
                "heightCm=20&%68eightCm=30",
                "finish=preto&finish=branco",
                "widthCm=20&unexpected=1"
            })
    void rejectsInvalidVariantFiltersBeforeDatabaseAccess(String query) throws Exception {
        var response = request("/api/products?" + query, "GET");
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_QUERY", json(response).get("error").getAsString());
        assertEquals(0, repository.calls);
    }

    @Test
    void detailRejectsVariantFilters() throws Exception {
        assertEquals(400, request("/api/products/1?finish=preto", "GET").statusCode());
        assertEquals(0, repository.detailCalls);
    }

    private HttpResponse<String> request(String path, String method) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + path))
                        .timeout(Duration.ofSeconds(5))
                        .method(method, HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static class StubRepository extends ProductRepository {
        int calls;
        int detailCalls;
        int lastPage;
        String lastCategory;
        String lastSearch;
        ProductSort lastSort;
        BigDecimal lastMinPrice;
        BigDecimal lastMaxPrice;
        BigDecimal lastWidth;
        BigDecimal lastHeight;
        String lastFinish;
        boolean fail;
        final List<ProductSummary> catalog = List.of(
                new ProductSummary(
                        1,
                        "Moldura \"Clássica\"",
                        "moldura-classica",
                        new Category(1, "Molduras", "molduras"),
                        new BigDecimal("69.90"),
                        true,
                        true),
                new ProductSummary(
                        2,
                        "Espelho",
                        "espelho",
                        new Category(3, "Espelhos", "espelhos"),
                        new BigDecimal("249.90"),
                        false,
                        false));

        @Override
        public ProductPage findActivePage(ProductFilter filter) throws SQLException {
            int page = filter.page();
            String categorySlug = filter.categorySlug();
            String searchTerm = filter.searchTerm();
            ProductSort sort = filter.sort();
            lastMinPrice = filter.minPrice();
            lastMaxPrice = filter.maxPrice();
            lastWidth = filter.widthCm();
            lastHeight = filter.heightCm();
            lastFinish = filter.finish();
            calls++;
            lastPage = page;
            lastCategory = categorySlug;
            lastSearch = searchTerm;
            lastSort = sort;
            if (fail) throw new SQLException("DB_DETAIL_SENTINEL");
            var items = page == 1
                    ? catalog.stream()
                            .filter(p ->
                                    categorySlug == null || p.category().slug().equals(categorySlug))
                            .filter(p -> searchTerm == null
                                    || p.name().toLowerCase(Locale.ROOT).contains(searchTerm.toLowerCase(Locale.ROOT)))
                            .filter(p -> filter.minPrice() == null
                                    || p.startingPrice().compareTo(filter.minPrice()) >= 0)
                            .filter(p -> filter.maxPrice() == null
                                    || p.startingPrice().compareTo(filter.maxPrice()) <= 0)
                            .toList()
                    : List.<ProductSummary>of();
            return new ProductPage(items, page, PAGE_SIZE, false);
        }

        @Override
        public Optional<ProductDetail> findActiveById(long id) {
            detailCalls++;
            if (id != 1) return Optional.empty();
            return Optional.of(new ProductDetail(
                    1,
                    "Moldura \"Clássica\"",
                    "moldura-classica",
                    "Descrição",
                    "Madeira",
                    catalog.getFirst().category(),
                    true,
                    List.of(),
                    List.of()));
        }
    }
}
