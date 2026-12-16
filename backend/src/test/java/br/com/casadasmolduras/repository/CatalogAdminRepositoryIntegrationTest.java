package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.AdminCatalog.*;
import br.com.casadasmolduras.model.CatalogForms.*;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class CatalogAdminRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("catalog_test");
    static final CatalogAdminRepository catalog = new CatalogAdminRepository() {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static long actor;

    static Connection app() throws SQLException {
        return db.app();
    }

    static Connection owner() throws SQLException {
        return db.owner();
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        actor = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Administração','loja@exemplo.test','hash') RETURNING id");
    }

    static long number(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(CheckoutException.class, action::run);
        assertEquals(code, error.code());
    }

    static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    static long category() throws SQLException {
        return catalog.createCategory(new CategoryForm("Molduras", unique("molduras"), true))
                .id();
    }

    static ProductForm product(long category, String slug, boolean featured, boolean active) {
        return new ProductForm(
                category,
                "Moldura Lisboa",
                slug,
                "Moldura em madeira maciça.\nAcompanha vidro.",
                "Madeira maciça",
                featured,
                active);
    }

    static VariantForm variant(String price, boolean active) {
        return new VariantForm(
                new BigDecimal("30"), new BigDecimal("40.5"), "INTERNAL", "Preto fosco", new BigDecimal(price), active);
    }

    static NewVariant newVariant(String sku, int stock) {
        return new NewVariant(sku, stock, variant("89.9", true));
    }

    @Test
    void categoriesAreCreatedRenamedAndDeactivated() throws Exception {
        String slug = unique("espelhos");
        var created = catalog.createCategory(new CategoryForm("  Espelhos ", slug, true));
        assertEquals("Espelhos", created.name());
        assertTrue(created.active());
        assertEquals(0, created.productCount());
        business("CATEGORY_SLUG_IN_USE", () -> catalog.createCategory(new CategoryForm("Outra", slug, true)));
        var updated = catalog.updateCategory(created.id(), new CategoryForm("Espelhos decorativos", slug, false));
        assertEquals("Espelhos decorativos", updated.name());
        assertFalse(updated.active());
        business(
                "CATEGORY_NOT_FOUND",
                () -> catalog.updateCategory(Long.MAX_VALUE, new CategoryForm("X", unique("x"), true)));
        assertTrue(catalog.categories().stream().anyMatch(item -> item.id() == created.id() && !item.active()));
    }

    @Test
    void productStartsAsDraftAndGoesOnSaleOnlyWithActiveVariant() throws Exception {
        long category = category();
        String slug = unique("moldura-lisboa");
        var draft = catalog.createProduct(product(category, slug, true, false));
        assertFalse(draft.active());
        assertTrue(draft.featured());
        assertEquals("Moldura em madeira maciça.\nAcompanha vidro.", draft.description());
        business(
                "PRODUCT_WITHOUT_ACTIVE_VARIANT",
                () -> catalog.createProduct(product(category, unique("p"), false, true)));
        business("PRODUCT_SLUG_IN_USE", () -> catalog.createProduct(product(category, slug, false, false)));
        business("CATEGORY_NOT_FOUND", () -> catalog.createProduct(product(Long.MAX_VALUE, unique("p"), false, false)));
        business(
                "PRODUCT_WITHOUT_ACTIVE_VARIANT",
                () -> catalog.updateProduct(draft.id(), product(category, slug, true, true)));
        String sku = unique("LISBOA").toUpperCase();
        UUID key = UUID.randomUUID();
        var created = catalog.createVariant(actor, draft.id(), key, newVariant(sku, 5));
        assertFalse(created.replayed());
        var variant = created.product().variants().getFirst();
        assertEquals(sku, variant.sku());
        assertEquals(5, variant.stockQuantity());
        assertEquals(0, variant.reservedQuantity());
        assertEquals(new BigDecimal("40.50"), variant.heightCm());
        assertEquals(new BigDecimal("89.90"), variant.price());
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM stock_movements WHERE product_variant_id=? AND movement_type='INITIAL_STOCK' AND stock_delta=5 AND performed_by=?",
                        variant.id(),
                        actor));
        assertTrue(catalog.createVariant(actor, draft.id(), key, newVariant(sku, 5))
                .replayed());
        assertEquals(1, number("SELECT count(*) FROM stock_movements WHERE product_variant_id=?", variant.id()));
        business(
                "VARIANT_IDEMPOTENCY_CONFLICT",
                () -> catalog.createVariant(actor, draft.id(), key, newVariant(sku, 6)));
        business("SKU_IN_USE", () -> catalog.createVariant(actor, draft.id(), UUID.randomUUID(), newVariant(sku, 0)));
        var onSale = catalog.updateProduct(draft.id(), product(category, slug, false, true));
        assertTrue(onSale.active());
        assertFalse(onSale.featured());
        business("LAST_ACTIVE_VARIANT", () -> catalog.updateVariant(variant.id(), variant("89.90", false)));
        var second = catalog.createVariant(
                        actor,
                        draft.id(),
                        UUID.randomUUID(),
                        newVariant(unique("LISBOA-B").toUpperCase(), 0))
                .product();
        assertEquals(2, second.variants().size());
        assertEquals(0, second.variants().get(1).stockQuantity());
        assertEquals(
                0,
                number(
                        "SELECT count(*) FROM stock_movements WHERE product_variant_id=?",
                        second.variants().get(1).id()));
        var repriced = catalog.updateVariant(variant.id(), variant("99.50", false));
        assertFalse(repriced.variants().getFirst().active());
        assertEquals(new BigDecimal("99.50"), repriced.variants().getFirst().price());
        assertEquals(5, repriced.variants().getFirst().stockQuantity());
        business("VARIANT_NOT_FOUND", () -> catalog.updateVariant(Long.MAX_VALUE, variant("10", true)));
        business(
                "PRODUCT_NOT_FOUND",
                () -> catalog.createVariant(
                        actor,
                        Long.MAX_VALUE,
                        UUID.randomUUID(),
                        newVariant(unique("NONE").toUpperCase(), 1)));
    }

    @Test
    void listFiltersByNameSkuCategoryAndSituation() throws Exception {
        long category = category(), other = category();
        var a = catalog.createProduct(product(category, unique("lista-a"), false, false));
        String sku = unique("FILTRO").toUpperCase();
        catalog.createVariant(actor, a.id(), UUID.randomUUID(), newVariant(sku, 1));
        catalog.updateProduct(a.id(), product(category, a.slug(), false, true));
        var b = catalog.createProduct(product(other, unique("lista-b"), false, false));
        var bySku =
                catalog.products(new Filter(1, sku.toLowerCase(), null, null)).items();
        assertEquals(1, bySku.size());
        assertEquals(a.id(), bySku.getFirst().id());
        assertEquals(new BigDecimal("89.90"), bySku.getFirst().startingPrice());
        var inCategory = catalog.products(new Filter(1, null, other, null)).items();
        assertEquals(List.of(b.id()), inCategory.stream().map(ProductItem::id).toList());
        assertNull(inCategory.getFirst().startingPrice());
        assertEquals(0, inCategory.getFirst().variantCount());
        assertTrue(
                catalog.products(new Filter(1, null, category, false)).items().isEmpty());
        assertEquals(
                1, catalog.products(new Filter(1, null, category, true)).items().size());
    }

    @Test
    void imagesAreAddedReorderedAndRemoved() throws Exception {
        var product = catalog.createProduct(product(category(), unique("imagens"), false, false));
        catalog.addImage(product.id(), new ImageForm("/images/lisboa-frente.webp", "Moldura vista de frente"));
        catalog.addImage(product.id(), new ImageForm("https://exemplo.test/lisboa-lado.webp", "Moldura vista de lado"));
        var three = catalog.addImage(product.id(), new ImageForm("/images/lisboa-parede.webp", "Moldura na parede"));
        assertEquals(
                List.of(0, 1, 2),
                three.images().stream().map(image -> image.displayOrder()).toList());
        long last = three.images().get(2).id();
        var moved = catalog.moveImage(last, true);
        assertEquals(last, moved.images().get(1).id());
        var top = catalog.moveImage(moved.images().getFirst().id(), true);
        assertEquals(
                moved.images().stream().map(image -> image.id()).toList(),
                top.images().stream().map(image -> image.id()).toList());
        var removed = catalog.deleteImage(top.images().getFirst().id());
        assertEquals(2, removed.images().size());
        assertEquals(last, removed.images().getFirst().id());
        business(
                "IMAGE_NOT_FOUND",
                () -> catalog.deleteImage(top.images().getFirst().id()));
        for (int i = removed.images().size(); i < CatalogAdminRepository.MAX_IMAGES; i++)
            catalog.addImage(product.id(), new ImageForm("/images/extra-" + i + ".webp", "Detalhe " + i));
        business("IMAGE_LIMIT", () -> catalog.addImage(product.id(), new ImageForm("/images/demais.webp", "Demais")));
    }

    @Test
    void concurrentVariantConfirmationCreatesOneVariant() throws Exception {
        var product = catalog.createProduct(product(category(), unique("concorrencia"), false, false));
        String sku = unique("CONC").toUpperCase();
        UUID key = UUID.randomUUID();
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Result>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                calls.add(pool.submit(() -> catalog.createVariant(actor, product.id(), key, newVariant(sku, 3))));
            int fresh = 0;
            for (var call : calls) if (!call.get(20, TimeUnit.SECONDS).replayed()) fresh++;
            assertEquals(1, fresh);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, number("SELECT count(*) FROM product_variants WHERE sku=?", sku));
        assertEquals(3, number("SELECT stock_quantity FROM product_variants WHERE sku=?", sku));
    }

    @Test
    void applicationRoleCannotDeleteCatalogOrRewriteSku() throws Exception {
        var product = catalog.createProduct(product(category(), unique("privilegios"), false, false));
        long variant = catalog.createVariant(
                        actor,
                        product.id(),
                        UUID.randomUUID(),
                        newVariant(unique("PRIV").toUpperCase(), 0))
                .product()
                .variants()
                .getFirst()
                .id();
        for (String sql : List.of(
                "DELETE FROM products WHERE id=" + product.id(),
                "DELETE FROM product_variants WHERE id=" + variant,
                "UPDATE product_variants SET sku='OUTRO' WHERE id=" + variant,
                "DELETE FROM categories WHERE id=" + product.categoryId(),
                "UPDATE product_images SET image_url='/x.webp'",
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity) VALUES ("
                        + product.id() + ",'X',1,1,'INTERNAL','X',1,5)")) {
            try (var c = app();
                    var s = c.createStatement()) {
                var error = assertThrows(SQLException.class, () -> s.execute(sql), sql);
                assertEquals("42501", error.getSQLState(), sql);
            }
        }
    }
}
