package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class InventoryRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("inventory_test");

    static Connection owner() throws SQLException {
        return db.owner();
    }

    static final InventoryRepository inventory = new InventoryRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };
    static final OrderRepository orders =
            new OrderRepository(new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"))) {
                @Override
                protected Connection open() throws SQLException {
                    return db.app();
                }
            };
    static long actor, other;

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        actor = insert(
                "INSERT INTO users(name,email,password_hash) VALUES ('Inventory test operator','estoque@exemplo.test','hash') RETURNING id");
        other = insert(
                "INSERT INTO users(name,email,password_hash) VALUES ('Other operator','outro@exemplo.test','hash') RETURNING id");
    }

    static long insert(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    static long count(String sql, Object... args) throws SQLException {
        return insert(sql, args);
    }

    static long variant(int stock, int reserved) throws SQLException {
        long category = insert(
                "INSERT INTO categories(name,slug) VALUES ('Inventory fixture',?) RETURNING id",
                "inventory-" + UUID.randomUUID());
        long product = insert(
                "INSERT INTO products(category_id,name,slug,description,material,is_active) VALUES (?,'Inventory fixture',?,'Texto.','Madeira',true) RETURNING id",
                category,
                "inventory-" + UUID.randomUUID());
        long id = insert("""
            INSERT INTO product_variants(product_id,sku,finish,width_cm,height_cm,measurement_reference,price,stock_quantity,reserved_quantity)
            VALUES (?,?,'Natural',20,30,'INTERNAL',50,?,?) RETURNING id
            """, product, "INV-" + UUID.randomUUID(), stock, reserved);
        if (stock > 0) insert("""
            INSERT INTO stock_movements(product_variant_id,movement_type,stock_delta,reserved_delta,reason,operation_key)
            VALUES (?,'INITIAL_STOCK',?,0,'Opening fixture',?) RETURNING id
            """, id, stock, UUID.randomUUID());
        if (reserved > 0) insert("""
            INSERT INTO stock_movements(product_variant_id,movement_type,stock_delta,reserved_delta,reason,operation_key)
            VALUES (?,'RESERVATION',0,?,'Reservation fixture',?) RETURNING id
            """, id, reserved, UUID.randomUUID());
        return id;
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) throws Exception {
        ApiException exception = assertThrows(ApiException.class, action::run);
        assertEquals(code, exception.code());
    }

    @Test
    void adjustmentIsAtomicIdempotentAndProtectsReservations() throws Exception {
        long id = variant(5, 3);
        UUID key = UUID.randomUUID();
        var request = new StockAdjustmentRequest(-2, "Physical reconciliation");
        var first = inventory.adjust(actor, id, key, request);
        assertEquals(3, first.detail().item().stockQuantity());
        assertEquals(3, first.detail().item().reservedQuantity());
        assertEquals(0, first.detail().item().availableQuantity());
        assertTrue(first.detail().item().lowStock());
        assertEquals(actor, first.detail().history().getFirst().performedBy());
        assertEquals(0, first.detail().history().getFirst().reservedDelta());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<InventoryRepository.Adjustment>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) results.add(pool.submit(() -> inventory.adjust(actor, id, key, request)));
            for (var result : results) assertTrue(result.get().replayed());
        }
        assertEquals(1, count("SELECT count(*) FROM stock_movements WHERE operation_key=?", key));
        assertTrue(inventory.findByKey(actor, id, key).replayed());
        business("ADJUSTMENT_NOT_FOUND", () -> inventory.findByKey(other, id, key));
        business("ADJUSTMENT_IDEMPOTENCY_CONFLICT", () -> inventory.adjust(other, id, key, request));
        business(
                "ADJUSTMENT_IDEMPOTENCY_CONFLICT",
                () -> inventory.adjust(actor, id, key, new StockAdjustmentRequest(-1, "Physical reconciliation")));
        business(
                "ADJUSTMENT_IDEMPOTENCY_CONFLICT",
                () -> inventory.adjust(actor, id, key, new StockAdjustmentRequest(-2, "Other reason")));
        business(
                "STOCK_RESERVED",
                () -> inventory.adjust(
                        actor, id, UUID.randomUUID(), new StockAdjustmentRequest(-1, "Invalid removal")));
        inventory.adjust(actor, id, UUID.randomUUID(), new StockAdjustmentRequest(2, "Additional stock"));
        assertEquals(
                5,
                inventory.adjust(actor, id, key, request).detail().item().stockQuantity(),
                "Replay returns current stock without applying delta again");

        long failed = variant(4, 0);
        UUID failedKey = UUID.randomUUID();
        assertThrows(
                SQLException.class,
                () -> inventory.adjust(
                        Long.MAX_VALUE, failed, failedKey, new StockAdjustmentRequest(3, "Invalid operator FK")));
        assertEquals(
                4, inventory.find(failed).item().stockQuantity(), "Stock update rolls back when audit insert fails");
        assertEquals(0, count("SELECT count(*) FROM stock_movements WHERE operation_key=?", failedKey));
        inventory.adjust(actor, failed, failedKey, new StockAdjustmentRequest(3, "Invalid operator FK"));
        assertEquals(7, inventory.find(failed).item().stockQuantity());

        long large = variant(Integer.MAX_VALUE, 0);
        business(
                "STOCK_LIMIT",
                () -> inventory.adjust(actor, large, UUID.randomUUID(), new StockAdjustmentRequest(1, "Overflow")));
        assertEquals(Integer.MAX_VALUE, inventory.find(large).item().stockQuantity());
        var initial = inventory.find(large).history().getFirst();
        UUID opening;
        try (var c = owner();
                var s = c.prepareStatement("SELECT operation_key FROM stock_movements WHERE id=?")) {
            s.setLong(1, initial.id());
            try (var r = s.executeQuery()) {
                r.next();
                opening = r.getObject(1, UUID.class);
            }
        }
        business(
                "ADJUSTMENT_IDEMPOTENCY_CONFLICT",
                () -> inventory.adjust(actor, large, opening, new StockAdjustmentRequest(-1, "Reuse opening")));
        assertEquals(0, count("""
            SELECT count(*) FROM product_variants v WHERE v.stock_quantity <>
            (SELECT COALESCE(sum(stock_delta),0) FROM stock_movements m WHERE m.product_variant_id=v.id)
            OR v.reserved_quantity <> (SELECT COALESCE(sum(reserved_delta),0) FROM stock_movements m WHERE m.product_variant_id=v.id)
            """));
    }

    @Test
    void independentRemovalsCompeteForAvailableStock() throws Exception {
        long id = variant(4, 2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++)
                results.add(pool.submit(() -> {
                    try {
                        inventory.adjust(
                                actor, id, UUID.randomUUID(), new StockAdjustmentRequest(-2, "Concurrent removal"));
                        return "OK";
                    } catch (ApiException exception) {
                        return exception.code();
                    }
                }));
            var statuses = new ArrayList<String>();
            for (var result : results) statuses.add(result.get());
            assertEquals(1, Collections.frequency(statuses, "OK"));
            assertEquals(1, Collections.frequency(statuses, "STOCK_RESERVED"));
        }
        assertEquals(2, inventory.find(id).item().stockQuantity());
        assertEquals(2, inventory.find(id).item().reservedQuantity());
    }

    @Test
    void checkoutAndAdjustmentCannotConsumeTheSameUnit() throws Exception {
        long id = variant(1, 0);
        var request =
                new CheckoutRequest(List.of(new CheckoutRequest.Item(id, 1)), "PICKUP", "Fixture customer", null, null);
        String hash = orders.review(actor, request).reviewHash();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var checkout = pool.submit(() -> {
                start.await();
                try {
                    orders.create(actor, request, hash, UUID.randomUUID());
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            });
            var adjustment = pool.submit(() -> {
                start.await();
                try {
                    inventory.adjust(
                            actor,
                            id,
                            UUID.randomUUID(),
                            new StockAdjustmentRequest(-1, "Concurrent physical removal"));
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            });
            start.countDown();
            assertNotEquals(checkout.get(), adjustment.get(), "Exactly one operation consumes the available unit");
        }
        var current = inventory.find(id).item();
        assertEquals(0, current.availableQuantity());
        assertTrue(current.stockQuantity() >= current.reservedQuantity());
    }

    @Test
    void filtersPaginationAndHistoryLimitUseDatabaseRows() throws Exception {
        long id = variant(2, 0);
        String sku = inventory.find(id).item().sku();
        assertEquals(
                1, inventory.list(new InventoryFilter(1, sku, true)).items().size());
        assertEquals(
                0,
                inventory.list(new InventoryFilter(1, "%", false)).items().size(),
                "Search treats wildcard literally");
        assertTrue(inventory.list(new InventoryFilter(1, "fixture natural " + sku, false)).items().stream()
                .anyMatch(item -> item.variantId() == id));
        assertEquals(
                0,
                inventory
                        .list(new InventoryFilter(1, sku + " dourada", false))
                        .items()
                        .size());
        try (var c = owner();
                var s = c.prepareStatement("UPDATE product_variants SET is_active=false WHERE id=?")) {
            s.setLong(1, id);
            s.executeUpdate();
        }
        assertFalse(inventory
                .list(new InventoryFilter(1, sku, true))
                .items()
                .getFirst()
                .variantActive());
        for (int i = 0; i < 22; i++) variant(3, 0);
        var first = inventory.list(new InventoryFilter(1, null, false));
        var second = inventory.list(new InventoryFilter(2, null, false));
        assertTrue(first.hasNext());
        assertEquals(20, first.items().size());
        assertTrue(
                second.items().getFirst().variantId() > first.items().getLast().variantId());
        assertEquals(
                0,
                inventory
                        .list(new InventoryFilter(Integer.MAX_VALUE, null, false))
                        .items()
                        .size());
        for (int i = 0; i < 51; i++)
            inventory.adjust(actor, id, UUID.randomUUID(), new StockAdjustmentRequest(1, "History fixture"));
        var detail = inventory.find(id);
        assertEquals(50, detail.history().size());
        assertTrue(detail.hasMoreHistory());
        assertTrue(detail.history().getFirst().id() > detail.history().getLast().id());
    }
}
