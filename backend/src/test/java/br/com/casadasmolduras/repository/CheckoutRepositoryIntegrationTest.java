package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.payment.SimulatedPaymentGateway;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class CheckoutRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("checkout_test");
    static final CheckoutSettings FEES = new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"));
    static final OrderRepository orders = orders();
    static final PaymentRepository payments = new PaymentRepository(orders, new SimulatedPaymentGateway()) {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static long ana, bruno, category, product;

    static OrderRepository orders() {
        return new OrderRepository(FEES) {
            @Override
            protected Connection open() throws SQLException {
                return app();
            }
        };
    }

    static Connection app() throws SQLException {
        return db.app();
    }

    static Connection owner() throws SQLException {
        return db.owner();
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        ana = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Ana','ana@exemplo.test','hash') RETURNING id");
        bruno = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Bruno','bruno@exemplo.test','hash') RETURNING id");
        category = number(
                "INSERT INTO categories(name,slug) VALUES ('Molduras',?) RETURNING id",
                "molduras-" + UUID.randomUUID());
        product = number(
                "INSERT INTO products(category_id,name,slug,description,material,is_active) VALUES (?,'Moldura Maresia',?,'Texto.','Pinus',true) RETURNING id",
                category,
                "maresia-" + UUID.randomUUID());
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

    static void sql(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            s.execute();
        }
    }

    static long variant(int stock) throws SQLException {
        return number(
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity) VALUES (?,?,20,30,'INTERNAL','Azul',69.90,?) RETURNING id",
                product,
                "MARESIA-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                stock);
    }

    static long stock(long variant) throws SQLException {
        return number("SELECT stock_quantity FROM product_variants WHERE id=?", variant);
    }

    static long reserved(long variant) throws SQLException {
        return number("SELECT reserved_quantity FROM product_variants WHERE id=?", variant);
    }

    static CheckoutRequest pickup(long variant, int quantity) {
        return new CheckoutRequest(List.of(new CheckoutRequest.Item(variant, quantity)), "PICKUP", "Ana", null, null);
    }

    static OrderDetail buy(long user, long variant, int quantity) throws SQLException {
        var request = pickup(variant, quantity);
        return orders.create(user, request, orders.review(user, request).reviewHash(), UUID.randomUUID())
                .order();
    }

    static PaymentRepository.Submission pay(long user, long order, String outcome) throws SQLException {
        return payments.simulate(user, order, UUID.randomUUID(), new PaymentRequest("PIX", outcome));
    }

    static void expire(long order) throws SQLException {
        sql(
                "UPDATE orders SET created_at=now()-interval '2 hours',reservation_expires_at=now()-interval '1 hour' WHERE id=?",
                order);
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(ApiException.class, action::run);
        assertEquals(code, error.code());
    }

    @BeforeEach
    void releasePendingOrders() throws SQLException {
        sql(
                "UPDATE orders SET created_at=now()-interval '2 hours',reservation_expires_at=now()-interval '1 hour' WHERE status='PENDING_PAYMENT'");
        sql("UPDATE orders SET created_at=now()-interval '2 hours' WHERE created_at > now()-interval '2 hours'");
        orders.expirePending();
    }

    @Test
    void customerCannotHoldMoreThanThreePendingOrders() throws Exception {
        long carla = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Carla',?,'hash') RETURNING id",
                "carla-" + UUID.randomUUID() + "@exemplo.test");
        long item = variant(10);
        var first = pickup(item, 1);
        var key = UUID.randomUUID();
        String hash = orders.review(carla, first).reviewHash();
        long firstId = orders.create(carla, first, hash, key).order().id();
        buy(carla, item, 1);
        buy(carla, item, 1);
        business("PENDING_ORDERS_LIMIT", () -> buy(carla, item, 1));
        assertEquals(3, reserved(item));
        assertTrue(orders.create(carla, first, hash, key).replayed());
        orders.cancel(carla, firstId);
        assertEquals("PENDING_PAYMENT", buy(carla, item, 1).status());
    }

    @Test
    void customerCannotCreateMoreThanTenOrdersPerHour() throws Exception {
        long carla = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Carla',?,'hash') RETURNING id",
                "carla-" + UUID.randomUUID() + "@exemplo.test");
        long item = variant(20);
        for (int i = 0; i < OrderRepository.MAX_ORDERS_PER_HOUR; i++)
            orders.cancel(carla, buy(carla, item, 1).id());
        business("TOO_MANY_ORDERS", () -> buy(carla, item, 1));
        assertEquals(20, stock(item));
    }

    @Test
    void concurrentPurchasesOfLastUnitReserveOnce() throws Exception {
        long last = variant(1);
        var requests = Map.of(ana, pickup(last, 1), bruno, pickup(last, 1));
        var hashes = new HashMap<Long, String>();
        for (var entry : requests.entrySet())
            hashes.put(
                    entry.getKey(),
                    orders.review(entry.getKey(), entry.getValue()).reviewHash());
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<OrderRepository.Creation>> results = new ArrayList<>();
            for (long user : List.of(ana, bruno))
                results.add(pool.submit(() -> {
                    start.await();
                    return orders.create(user, requests.get(user), hashes.get(user), UUID.randomUUID());
                }));
            start.countDown();
            int created = 0, refused = 0;
            for (var result : results) {
                try {
                    result.get(20, TimeUnit.SECONDS);
                    created++;
                } catch (ExecutionException exception) {
                    assertEquals(
                            "INSUFFICIENT_STOCK",
                            assertInstanceOf(ApiException.class, exception.getCause())
                                    .code());
                    refused++;
                }
            }
            assertEquals(1, created);
            assertEquals(1, refused);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, reserved(last));
        assertEquals(1, stock(last));
        assertEquals(1, number("SELECT count(*) FROM order_items WHERE product_variant_id=?", last));
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM stock_movements WHERE product_variant_id=? AND movement_type='RESERVATION'",
                        last));
    }

    @Test
    void declinedPaymentKeepsDeadlineAndApprovalSellsOnce() throws Exception {
        long variant = variant(12);
        var order = buy(ana, variant, 2);
        assertEquals(new BigDecimal("139.80"), order.total());
        assertEquals(2, reserved(variant));
        var declined = pay(ana, order.id(), "DECLINED");
        assertEquals("DECLINED", declined.payment().status());
        assertEquals("PENDING_PAYMENT", declined.order().status());
        assertEquals(order.reservationExpiresAt(), declined.order().reservationExpiresAt());
        assertEquals(2, reserved(variant));
        assertEquals(12, stock(variant));
        var approved = pay(ana, order.id(), "APPROVED");
        assertEquals("CONFIRMED", approved.order().status());
        assertEquals(order.reservationExpiresAt(), approved.order().reservationExpiresAt());
        assertEquals(10, stock(variant));
        assertEquals(0, reserved(variant));
        business("ORDER_NOT_PAYABLE", () -> pay(ana, order.id(), "APPROVED"));
        assertEquals(10, stock(variant));
        assertEquals(
                1, number("SELECT count(*) FROM payment_attempts WHERE order_id=? AND status='APPROVED'", order.id()));
    }

    @Test
    void expiredOrderRejectsApprovalAndReleasesReservationOnce() throws Exception {
        long variant = variant(5);
        var order = buy(ana, variant, 3);
        expire(order.id());
        business("ORDER_EXPIRED", () -> pay(ana, order.id(), "APPROVED"));
        assertEquals("EXPIRED", orders.find(ana, order.id()).status());
        assertEquals(0, reserved(variant));
        assertEquals(5, stock(variant));
        business("ORDER_EXPIRED", () -> pay(ana, order.id(), "APPROVED"));
        assertEquals(0, number("SELECT count(*) FROM payment_attempts WHERE order_id=?", order.id()));
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM stock_movements WHERE order_id=? AND movement_type='RESERVATION_RELEASE'",
                        order.id()));
    }

    @Test
    void readingAnOverdueOrderShowsItExpiredWithoutWriting() throws Exception {
        long variant = variant(2);
        var order = buy(ana, variant, 2);
        expire(order.id());
        assertEquals("EXPIRED", orders.find(ana, order.id()).status());
        assertTrue(orders.list(ana).stream()
                .anyMatch(item -> item.id() == order.id() && item.status().equals("EXPIRED")));
        try (var c = owner();
                var s = c.prepareStatement("SELECT status FROM orders WHERE id=?")) {
            s.setLong(1, order.id());
            try (var r = s.executeQuery()) {
                r.next();
                assertEquals("PENDING_PAYMENT", r.getString(1));
            }
        }
        assertEquals(2, reserved(variant));
        assertTrue(orders.expirePending() >= 1);
        assertEquals(0, reserved(variant));
    }

    @Test
    void reservationsLeftByAPreviousRunAreRecoveredByANewInstance() throws Exception {
        long variant = variant(4);
        var order = buy(bruno, variant, 4);
        assertEquals(4, reserved(variant));
        expire(order.id());
        var restarted = orders();
        assertTrue(restarted.expirePending() >= 1);
        assertEquals(0, restarted.expirePending());
        assertEquals("EXPIRED", restarted.find(bruno, order.id()).status());
        assertEquals(0, reserved(variant));
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM order_history WHERE order_id=? AND previous_status='PENDING_PAYMENT' AND new_status='EXPIRED'",
                        order.id()));
        assertEquals(4, buy(ana, variant, 4).items().get(0).quantity());
    }

    @Test
    void deactivatedCatalogKeepsOrderItemsAndValues() throws Exception {
        long otherProduct = number(
                "INSERT INTO products(category_id,name,slug,description,material,is_active) VALUES (?,'Quadro Lisboa',?,'Texto.','Carvalho',true) RETURNING id",
                category,
                "lisboa-" + UUID.randomUUID());
        long variant = number(
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity) VALUES (?,?,40,50,'EXTERNAL','Natural',189.90,3) RETURNING id",
                otherProduct,
                "LISBOA-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        var order = buy(ana, variant, 1);
        pay(ana, order.id(), "APPROVED");
        sql("UPDATE product_variants SET price=199.90,is_active=false WHERE id=?", variant);
        sql("UPDATE products SET name='Quadro Lisboa Novo',is_active=false WHERE id=?", otherProduct);
        var line = orders.find(ana, order.id()).items().get(0);
        assertEquals("Quadro Lisboa", line.productName());
        assertEquals(new BigDecimal("189.90"), line.unitPrice());
        assertEquals("Carvalho", line.material());
        assertEquals(new BigDecimal("189.90"), orders.find(ana, order.id()).total());
        business("ITEM_UNAVAILABLE", () -> orders.review(bruno, pickup(variant, 1)));
    }

    @Test
    void customerCannotReadAnotherCustomersOrder() throws Exception {
        var order = buy(ana, variant(2), 1);
        var error = assertThrows(ApiException.class, () -> orders.find(bruno, order.id()));
        assertEquals(404, error.status());
        assertThrows(ApiException.class, () -> pay(bruno, order.id(), "APPROVED"));
        assertEquals("PENDING_PAYMENT", orders.find(ana, order.id()).status());
    }
}
