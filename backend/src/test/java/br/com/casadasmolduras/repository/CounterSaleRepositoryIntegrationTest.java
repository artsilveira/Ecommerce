package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.CounterSaleRequest;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class CounterSaleRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("counter_sales_test");
    static final CounterSaleRepository sales = new CounterSaleRepository() {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static long actor, other, product;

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
                "INSERT INTO users(name,email,password_hash) VALUES ('Balcão','balcao@exemplo.test','hash') RETURNING id");
        other = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Outra loja','outra@exemplo.test','hash') RETURNING id");
        long category = number(
                "INSERT INTO categories(name,slug) VALUES ('Balcão',?) RETURNING id", "balcao-" + UUID.randomUUID());
        product = number(
                "INSERT INTO products(category_id,name,slug,description,material,is_active) VALUES (?,'Moldura Porto',?,'Texto.','Pinus',true) RETURNING id",
                category,
                "porto-" + UUID.randomUUID());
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

    static long variant(int stock, int reserved, String price) throws SQLException {
        return number(
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity,reserved_quantity) VALUES (?,?,20,30,'INTERNAL','Natural',?,?,?) RETURNING id",
                product,
                "PORTO-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                new BigDecimal(price),
                stock,
                reserved);
    }

    static long stock(long variant) throws SQLException {
        return number("SELECT stock_quantity FROM product_variants WHERE id=?", variant);
    }

    static CounterSaleRequest request(String total, long[]... items) {
        return new CounterSaleRequest(
                Arrays.stream(items)
                        .map(item -> new CounterSaleRequest.Item(item[0], (int) item[1]))
                        .toList(),
                "CASH",
                " Joana ",
                null,
                new BigDecimal(total));
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(CheckoutException.class, action::run);
        assertEquals(code, error.code());
    }

    @Test
    void saleReducesStockOnceWithSnapshotAndMovements() throws Exception {
        long a = variant(10, 0, "89.90"), b = variant(4, 0, "35.00");
        UUID key = UUID.randomUUID();
        var created = sales.create(actor, key, request("249.80", new long[] {b, 2}, new long[] {a, 2}));
        assertFalse(created.replayed());
        var sale = created.sale();
        assertEquals(new BigDecimal("249.80"), sale.total());
        assertEquals("Joana", sale.customerName());
        assertEquals("CASH", sale.paymentMethod());
        assertEquals("Balcão", sale.performerName());
        assertEquals(2, sale.items().size());
        assertEquals(
                new BigDecimal("179.80"),
                sale.items().stream()
                        .filter(line -> line.variantId() == a)
                        .findFirst()
                        .orElseThrow()
                        .lineTotal());
        assertEquals(8, stock(a));
        assertEquals(2, stock(b));
        assertTrue(sale.items().stream()
                .filter(line -> line.variantId() == b)
                .findFirst()
                .orElseThrow()
                .lowStock());
        assertEquals(
                2,
                number(
                        "SELECT count(*) FROM stock_movements WHERE counter_sale_id=? AND movement_type='COUNTER_SALE' AND reserved_delta=0 AND performed_by=?",
                        sale.id(),
                        actor));
        assertEquals(
                -2,
                number(
                        "SELECT stock_delta FROM stock_movements WHERE counter_sale_id=? AND product_variant_id=?",
                        sale.id(),
                        a));
        assertTrue(sales.create(actor, key, request("249.80", new long[] {a, 2}, new long[] {b, 2}))
                .replayed());
        assertEquals(8, stock(a));
        business(
                "COUNTER_SALE_IDEMPOTENCY_CONFLICT",
                () -> sales.create(actor, key, request("179.80", new long[] {a, 2})));
        business(
                "COUNTER_SALE_IDEMPOTENCY_CONFLICT",
                () -> sales.create(other, key, request("249.80", new long[] {a, 2}, new long[] {b, 2})));
        assertEquals(sale.id(), sales.findByKey(actor, key).sale().id());
        business("COUNTER_SALE_NOT_FOUND", () -> sales.findByKey(other, key));
        assertTrue(sales.list(1).items().stream()
                .anyMatch(item -> item.id() == sale.id() && item.unitCount() == 4 && item.itemCount() == 2));
        number("UPDATE product_variants SET price=120 WHERE id=? RETURNING id", a);
        assertEquals(
                new BigDecimal("89.90"),
                sales.find(sale.id()).items().stream()
                        .filter(line -> line.variantId() == a)
                        .findFirst()
                        .orElseThrow()
                        .unitPrice());
    }

    @Test
    void reservedUnitsCannotBeSoldAndFailuresWriteNothing() throws Exception {
        long a = variant(5, 3, "50.00"), b = variant(9, 0, "10.00");
        long before = number("SELECT count(*) FROM counter_sales");
        business(
                "INSUFFICIENT_STOCK",
                () -> sales.create(actor, UUID.randomUUID(), request("150.00", new long[] {a, 3})));
        business(
                "COUNTER_SALE_PRICE_CHANGED",
                () -> sales.create(actor, UUID.randomUUID(), request("99.00", new long[] {a, 2})));
        business(
                "VARIANT_NOT_FOUND",
                () -> sales.create(
                        actor, UUID.randomUUID(), request("10.00", new long[] {b, 1}, new long[] {Long.MAX_VALUE, 1})));
        assertEquals(before, number("SELECT count(*) FROM counter_sales"));
        assertEquals(5, stock(a));
        assertEquals(9, stock(b));
        sales.create(actor, UUID.randomUUID(), request("100.00", new long[] {a, 2}));
        assertEquals(3, stock(a));
        assertEquals(3, number("SELECT reserved_quantity FROM product_variants WHERE id=?", a));
    }

    @Test
    void concurrentSalesOfLastUnitSellOnce() throws Exception {
        long a = variant(1, 0, "70.00");
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                calls.add(pool.submit(() ->
                        sales.create(actor, UUID.randomUUID(), request("70.00", new long[] {a, 1}))));
            int sold = 0, refused = 0;
            for (var call : calls)
                try {
                    call.get(20, TimeUnit.SECONDS);
                    sold++;
                } catch (ExecutionException exception) {
                    assertEquals("INSUFFICIENT_STOCK", ((CheckoutException) exception.getCause()).code());
                    refused++;
                }
            assertEquals(1, sold);
            assertEquals(3, refused);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, stock(a));
    }

    @Test
    void databaseProtectsSalesAndMovements() throws Exception {
        long a = variant(3, 0, "20.00");
        long id = sales.create(actor, UUID.randomUUID(), request("20.00", new long[] {a, 1}))
                .sale()
                .id();
        for (String sql : List.of(
                "UPDATE counter_sales SET total=1 WHERE id=" + id,
                "DELETE FROM counter_sales WHERE id=" + id,
                "UPDATE counter_sale_items SET quantity=9",
                "DELETE FROM counter_sale_items")) {
            try (var c = app();
                    var s = c.createStatement()) {
                var error = assertThrows(SQLException.class, () -> s.execute(sql), sql);
                assertEquals("42501", error.getSQLState(), sql);
            }
        }
        for (String sql : List.of(
                "INSERT INTO stock_movements(product_variant_id,movement_type,stock_delta,reserved_delta,reason,operation_key) VALUES ("
                        + a + ",'COUNTER_SALE',-1,0,'x','" + UUID.randomUUID() + "')",
                "INSERT INTO stock_movements(product_variant_id,counter_sale_id,movement_type,stock_delta,reserved_delta,reason,operation_key) VALUES ("
                        + a + "," + id + ",'ADJUSTMENT',-1,0,'x','" + UUID.randomUUID() + "')",
                "INSERT INTO stock_movements(product_variant_id,counter_sale_id,movement_type,stock_delta,reserved_delta,reason,operation_key) VALUES ("
                        + a + "," + id + ",'COUNTER_SALE',1,0,'x','" + UUID.randomUUID() + "')")) {
            try (var c = owner();
                    var s = c.createStatement()) {
                var error = assertThrows(SQLException.class, () -> s.execute(sql), sql);
                assertEquals("23514", error.getSQLState(), sql);
            }
        }
    }
}
