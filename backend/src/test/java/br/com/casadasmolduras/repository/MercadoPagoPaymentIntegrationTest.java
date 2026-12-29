package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.CheckoutRequest;
import br.com.casadasmolduras.model.OrderCancellationRequest;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.payment.MercadoPagoApi;
import br.com.casadasmolduras.payment.MercadoPagoException;
import br.com.casadasmolduras.payment.UnavailablePaymentGateway;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MercadoPagoPaymentIntegrationTest {
    static final TestDatabase db = new TestDatabase("mercado_pago_test");
    static final OrderRepository orders =
            new OrderRepository(new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"))) {
                @Override
                protected Connection open() throws SQLException {
                    return db.app();
                }
            };
    static final PaymentRepository payments = new PaymentRepository(orders, new UnavailablePaymentGateway()) {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };
    static final FakeApi api = new FakeApi();
    static final PaymentAlertRepository alerts = new PaymentAlertRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };
    static final MercadoPagoCheckout checkout =
            new MercadoPagoCheckout(api, payments, orders, null, null, alerts, "http://127.0.0.1:5173");
    static final long RUN = System.currentTimeMillis() * 1000;
    static long ana, bruno, product;

    static class FakeApi implements MercadoPagoApi {
        final List<Payment> payments = new CopyOnWriteArrayList<>();
        final Deque<Object> refundReplies = new ConcurrentLinkedDeque<>();
        final List<String> refundCalls = new CopyOnWriteArrayList<>();
        PreferenceRequest preference;
        boolean down;

        @Override
        public Refund refund(String paymentId, BigDecimal amount, String idempotencyKey) throws IOException {
            refundCalls.add("POST " + paymentId + " " + amount + " " + idempotencyKey);
            return reply();
        }

        @Override
        public Refund refund(String paymentId, String refundId) throws IOException {
            refundCalls.add("GET " + paymentId + " " + refundId);
            return reply();
        }

        private Refund reply() throws IOException {
            Object reply = refundReplies.poll();
            if (reply instanceof IOException exception) throw exception;
            if (reply == null) throw new IOException("sem resposta combinada");
            return (Refund) reply;
        }

        @Override
        public String createPreference(PreferenceRequest request) throws IOException {
            if (down) throw new IOException("fora do ar");
            preference = request;
            return "https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=teste";
        }

        @Override
        public Payment payment(String id) throws IOException {
            if (down) throw new IOException("fora do ar");
            return payments.stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
        }

        @Override
        public List<Payment> search(String externalReference) throws IOException {
            if (down) throw new IOException("fora do ar");
            return payments.stream()
                    .filter(p -> externalReference.equals(p.externalReference()))
                    .toList();
        }
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        ana = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Ana',?,'hash') RETURNING id",
                "ana-" + UUID.randomUUID() + "@exemplo.test");
        bruno = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Bruno',?,'hash') RETURNING id",
                "bruno-" + UUID.randomUUID() + "@exemplo.test");
        long category = number(
                "INSERT INTO categories(name,slug) VALUES ('Molduras',?) RETURNING id",
                "molduras-" + UUID.randomUUID());
        product = number(
                "INSERT INTO products(category_id,name,slug,description,material,is_active) VALUES (?,'Moldura Cedro',?,'Texto.','Cedro',true) RETURNING id",
                category,
                "cedro-" + UUID.randomUUID());
    }

    static final AdminOrderRepository admin = new AdminOrderRepository(orders) {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };
    static final MercadoPagoRefunds refunds = new MercadoPagoRefunds(api) {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };

    @BeforeEach
    void reset() throws SQLException {
        api.payments.clear();
        api.refundReplies.clear();
        api.refundCalls.clear();
        api.down = false;
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "UPDATE refunds SET status='DECLINED', failure_code='teste anterior', next_attempt_at=NULL WHERE status='PENDING'")) {
            s.execute();
        }
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "UPDATE orders SET created_at=now()-interval '2 hours',reservation_expires_at=now()-interval '1 hour' WHERE status='PENDING_PAYMENT'")) {
            s.execute();
        }
        orders.expirePending();
    }

    static long number(String sql, Object... args) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    static long variant(int stock) throws SQLException {
        return number(
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity) VALUES (?,?,20,30,'INTERNAL','Natural',89.90,?) RETURNING id",
                product,
                "CEDRO-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                stock);
    }

    static OrderDetail buy(long user, long variant) throws SQLException {
        number(
                "WITH aged AS (UPDATE orders SET created_at=created_at-interval '2 hours' RETURNING 1) SELECT count(*) FROM aged");
        var request = new CheckoutRequest(List.of(new CheckoutRequest.Item(variant, 1)), "PICKUP", "Ana", null, null);
        return orders.create(user, request, orders.review(user, request).reviewHash(), UUID.randomUUID())
                .order();
    }

    static MercadoPagoApi.Payment paid(String id, long order, String status, String amount) {
        return new MercadoPagoApi.Payment(
                String.valueOf(RUN + Long.parseLong(id)),
                status,
                status.equals("approved") ? "accredited" : "cc_rejected_other_reason",
                "pedido-" + order,
                new BigDecimal(amount),
                "BRL",
                "credit_card",
                "visa");
    }

    @Test
    void preferenceCarriesTheOrderTotalDeadlineAndReturnAddress() throws Exception {
        var order = buy(ana, variant(3));
        assertEquals(
                "https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=teste", checkout.start(ana, order.id()));
        assertEquals("pedido-" + order.id(), api.preference.reference());
        assertEquals(0, new BigDecimal("89.90").compareTo(api.preference.amount()));
        assertEquals("http://127.0.0.1:5173/pagamento/" + order.id(), api.preference.returnUrl());
        assertEquals(order.reservationExpiresAt(), api.preference.expiresAt().toString());
        assertEquals(
                "ORDER_NOT_FOUND",
                assertThrows(ApiException.class, () -> checkout.start(bruno, order.id()))
                        .code());
        api.down = true;
        assertEquals(
                "PAYMENT_PROVIDER_UNAVAILABLE",
                assertThrows(ApiException.class, () -> checkout.start(ana, order.id()))
                        .code());
    }

    @Test
    void approvedPaymentFoundOnReturnConfirmsOnceAndSells() throws Exception {
        long item = variant(3);
        var order = buy(ana, item);
        api.payments.add(paid("1001", order.id(), "rejected", "89.90"));
        api.payments.add(paid("1002", order.id(), "approved", "89.90"));
        api.payments.add(paid("1003", order.id(), "pending", "89.90"));
        assertEquals("CONFIRMED", checkout.sync(ana, order.id()).status());
        assertEquals("CONFIRMED", checkout.sync(ana, order.id()).status());
        checkout.notified(String.valueOf(RUN + 1002));
        var attempts = payments.list(ana, order.id());
        assertEquals(2, attempts.size());
        assertEquals(
                List.of("APPROVED", "DECLINED"),
                attempts.stream().map(a -> a.status()).toList());
        assertTrue(attempts.stream().allMatch(a -> a.provider().equals("MERCADO_PAGO")));
        assertEquals(2, number("SELECT stock_quantity FROM product_variants WHERE id=?", item));
        assertEquals(0, number("SELECT reserved_quantity FROM product_variants WHERE id=?", item));
        assertEquals(
                1,
                number("SELECT count(*) FROM stock_movements WHERE order_id=? AND movement_type='SALE'", order.id()));
        assertEquals(
                "ORDER_NOT_FOUND",
                assertThrows(ApiException.class, () -> checkout.sync(bruno, order.id()))
                        .code());
    }

    @Test
    void notificationConfirmsWithoutTheCustomer() throws Exception {
        var order = buy(bruno, variant(2));
        api.payments.add(paid("2001", order.id(), "approved", "89.90"));
        checkout.notified(String.valueOf(RUN + 2001));
        assertEquals("CONFIRMED", orders.find(bruno, order.id()).status());
    }

    @Test
    void wrongAmountSecondApprovalAndClosedOrdersAreNotRecorded() throws Exception {
        long item = variant(5);
        var cheap = buy(ana, item);
        api.payments.add(paid("3001", cheap.id(), "approved", "1.00"));
        assertEquals("PENDING_PAYMENT", checkout.sync(ana, cheap.id()).status());
        assertTrue(payments.list(ana, cheap.id()).isEmpty());

        api.payments.add(paid("3002", cheap.id(), "approved", "89.90"));
        api.payments.add(paid("3003", cheap.id(), "approved", "89.90"));
        assertEquals("CONFIRMED", checkout.sync(ana, cheap.id()).status());
        assertEquals(1, payments.list(ana, cheap.id()).size());
        assertEquals(4, number("SELECT stock_quantity FROM product_variants WHERE id=?", item));

        var cancelled = buy(ana, item);
        orders.cancel(ana, cancelled.id());
        api.payments.add(paid("3004", cancelled.id(), "approved", "89.90"));
        assertEquals("CANCELLED", checkout.sync(ana, cancelled.id()).status());
        assertTrue(payments.list(ana, cancelled.id()).isEmpty());
        assertEquals(4, number("SELECT stock_quantity FROM product_variants WHERE id=?", item));
        assertEquals(0, number("SELECT reserved_quantity FROM product_variants WHERE id=?", item));
        checkout.sync(ana, cheap.id());
        checkout.notified(String.valueOf(RUN + 3004));
        assertEquals("AMOUNT_MISMATCH", alert(3001));
        assertEquals("DUPLICATE_PAYMENT", alert(3003));
        assertEquals("ORDER_CLOSED", alert(3004));
        assertEquals(
                1,
                number("SELECT count(*) FROM payment_alerts WHERE provider_payment_id=?", String.valueOf(RUN + 3004)));
        assertEquals(
                cancelled.id(),
                number("SELECT order_id FROM payment_alerts WHERE provider_payment_id=?", String.valueOf(RUN + 3004)));
    }

    static String alert(long payment) throws SQLException {
        return text(
                "SELECT string_agg(kind, ',') FROM payment_alerts WHERE provider_payment_id=?",
                String.valueOf(RUN + payment));
    }

    @Test
    void reversedAndUnsupportedPaymentsBecomeAlertsTheStoreResolves() throws Exception {
        var order = buy(ana, variant(3));
        api.payments.add(paid("8001", order.id(), "approved", "89.90"));
        checkout.notified(String.valueOf(RUN + 8001));
        String payment = String.valueOf(RUN + 8001);
        api.payments.removeIf(p -> p.id().equals(payment));
        api.payments.add(new MercadoPagoApi.Payment(
                payment,
                "charged_back",
                "reimbursed",
                "pedido-" + order.id(),
                new BigDecimal("89.90"),
                "BRL",
                "credit_card",
                "visa"));
        checkout.notified(payment);
        checkout.notified(payment);
        assertEquals("PAYMENT_REVERSED", alert(8001));
        assertEquals("CONFIRMED", orders.find(ana, order.id()).status());

        long refunded = paidAndCancelled("8002");
        String other = String.valueOf(RUN + 8002);
        long refundedOrder = number(
                "SELECT a.order_id FROM refunds r JOIN payment_attempts a ON a.id=r.payment_attempt_id WHERE r.id=?",
                refunded);
        api.payments.removeIf(p -> p.id().equals(other));
        api.payments.add(new MercadoPagoApi.Payment(
                other,
                "refunded",
                "refunded",
                "pedido-" + refundedOrder,
                new BigDecimal("89.90"),
                "BRL",
                "credit_card",
                "visa"));
        checkout.notified(other);
        assertNull(alert(8002));

        var dollars = buy(bruno, variant(1));
        api.payments.add(new MercadoPagoApi.Payment(
                String.valueOf(RUN + 8003),
                "approved",
                "accredited",
                "pedido-" + dollars.id(),
                new BigDecimal("89.90"),
                "USD",
                "credit_card",
                "visa"));
        checkout.sync(bruno, dollars.id());
        assertEquals("UNSUPPORTED_PAYMENT", alert(8003));
        assertEquals("PENDING_PAYMENT", orders.find(bruno, dollars.id()).status());

        long id = number("SELECT id FROM payment_alerts WHERE provider_payment_id=?", payment);
        assertTrue(alerts.list(false).stream().anyMatch(a -> a.id() == id));
        var resolved = alerts.resolve(ana, id, "Contestação respondida no painel.");
        assertEquals("Ana", resolved.resolvedBy());
        assertNotNull(resolved.resolvedAt());
        assertTrue(alerts.list(false).stream().noneMatch(a -> a.id() == id));
        assertTrue(alerts.list(true).stream().anyMatch(a -> a.id() == id));
        assertEquals(
                "PAYMENT_ALERT_RESOLVED",
                assertThrows(ApiException.class, () -> alerts.resolve(ana, id, "De novo."))
                        .code());
        assertEquals(
                "PAYMENT_ALERT_NOT_FOUND",
                assertThrows(ApiException.class, () -> alerts.resolve(ana, Long.MAX_VALUE, "Nada."))
                        .code());
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_table_privilege('ecommerce_app','public.payment_alerts','DELETE') OR has_column_privilege('ecommerce_app','public.payment_alerts','detail','UPDATE') THEN 1 ELSE 0 END"));
    }

    @Test
    void expiredOrderCannotStartPaymentAndProviderOutageIsReported() throws Exception {
        var order = buy(ana, variant(1));
        try (var c = db.owner();
                var s = c.prepareStatement(
                        "UPDATE orders SET created_at=now()-interval '2 hours',reservation_expires_at=now()-interval '1 minute' WHERE id=?")) {
            s.setLong(1, order.id());
            s.execute();
        }
        assertEquals(
                "ORDER_EXPIRED",
                assertThrows(ApiException.class, () -> checkout.start(ana, order.id()))
                        .code());
        api.down = true;
        assertEquals(
                "PAYMENT_PROVIDER_UNAVAILABLE",
                assertThrows(ApiException.class, () -> checkout.sync(ana, order.id()))
                        .code());
    }

    static String text(String sql, Object... args) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getString(1);
            }
        }
    }

    static void due(long refund) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement("UPDATE refunds SET next_attempt_at=now() WHERE id=?")) {
            s.setLong(1, refund);
            s.execute();
        }
    }

    static long paidAndCancelled(String paymentId) throws Exception {
        var order = buy(ana, variant(2));
        api.payments.add(paid(paymentId, order.id(), "approved", "89.90"));
        assertEquals("CONFIRMED", checkout.sync(ana, order.id()).status());
        var cancelled = admin.cancel(
                ana, order.id(), UUID.randomUUID(), new OrderCancellationRequest("CONFIRMED", "Cliente desistiu."));
        assertEquals("CANCELLED", cancelled.detail().order().status());
        var refund = cancelled.detail().refunds().getFirst();
        assertEquals("PENDING", refund.status());
        assertEquals("MERCADO_PAGO", refund.provider());
        return refund.id();
    }

    @Test
    void cancellationRefundStaysPendingUntilMercadoPagoApprovesIt() throws Exception {
        long refund = paidAndCancelled("5001");
        String payment = String.valueOf(RUN + 5001);
        String key = text("SELECT idempotency_key::text FROM refunds WHERE id=?", refund);

        api.refundReplies.add(new IOException("fora do ar"));
        assertEquals(1, refunds.processDue());
        assertEquals("PENDING", text("SELECT status FROM refunds WHERE id=?", refund));
        assertEquals(1, number("SELECT attempts FROM refunds WHERE id=?", refund));
        assertEquals("fora do ar", text("SELECT last_error FROM refunds WHERE id=?", refund));
        assertEquals(1, number("SELECT count(*) FROM refunds WHERE id=? AND next_attempt_at > now()", refund));
        assertEquals(0, refunds.processDue());

        due(refund);
        api.refundReplies.add(new MercadoPagoApi.Refund("777", "in_process"));
        assertEquals(1, refunds.processDue());
        assertEquals("PENDING", text("SELECT status FROM refunds WHERE id=?", refund));
        assertEquals("777", text("SELECT provider_refund_id FROM refunds WHERE id=?", refund));

        due(refund);
        api.refundReplies.add(new MercadoPagoApi.Refund("777", "approved"));
        assertEquals(1, refunds.processDue());
        assertEquals("APPROVED", text("SELECT status FROM refunds WHERE id=?", refund));
        assertEquals(3, number("SELECT attempts FROM refunds WHERE id=?", refund));
        assertNull(text("SELECT next_attempt_at::text FROM refunds WHERE id=?", refund));
        assertEquals(
                List.of(
                        "POST " + payment + " 89.90 " + key,
                        "POST " + payment + " 89.90 " + key,
                        "GET " + payment + " 777"),
                api.refundCalls);
        assertEquals(0, refunds.processDue());
    }

    @Test
    void refusedRefundIsDeclinedUnlessThePaymentWasAlreadyRefunded() throws Exception {
        long refused = paidAndCancelled("6001");
        api.refundReplies.add(new MercadoPagoException(400, "Mercado Pago respondeu 400."));
        assertEquals(1, refunds.processDue());
        assertEquals("DECLINED", text("SELECT status FROM refunds WHERE id=?", refused));
        assertEquals(
                "Mercado Pago recusou o estorno (400)", text("SELECT failure_code FROM refunds WHERE id=?", refused));
        assertEquals("REFUND_DECLINED", alert(6001));
        assertEquals(
                refused,
                number("SELECT refund_id FROM payment_alerts WHERE provider_payment_id=?", String.valueOf(RUN + 6001)));

        long panel = paidAndCancelled("6002");
        String payment = String.valueOf(RUN + 6002);
        api.payments.removeIf(p -> p.id().equals(payment));
        api.payments.add(new MercadoPagoApi.Payment(
                payment, "refunded", "refunded", "pedido-0", new BigDecimal("89.90"), "BRL", "credit_card", "visa"));
        api.refundReplies.add(new MercadoPagoException(400, "Mercado Pago respondeu 400."));
        assertEquals(1, refunds.processDue());
        assertEquals("APPROVED", text("SELECT status FROM refunds WHERE id=?", panel));

        long rejected = paidAndCancelled("6003");
        api.refundReplies.add(new MercadoPagoApi.Refund("888", "rejected"));
        assertEquals(1, refunds.processDue());
        assertEquals("DECLINED", text("SELECT status FROM refunds WHERE id=?", rejected));
        assertEquals("888", text("SELECT provider_refund_id FROM refunds WHERE id=?", rejected));
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_table_privilege('ecommerce_app','public.refunds','DELETE') THEN 1 ELSE 0 END"));
    }

    @Test
    void concurrentProcessorsCallMercadoPagoOncePerRefund() throws Exception {
        long first = paidAndCancelled("7001");
        long second = paidAndCancelled("7002");
        for (int i = 0; i < 2; i++)
            api.refundReplies.add(new MercadoPagoApi.Refund(String.valueOf(900 + i), "approved"));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                futures.add(pool.submit(() -> {
                    start.await();
                    return refunds.processDue();
                }));
            start.countDown();
            int total = 0;
            for (var future : futures) total += future.get();
            assertEquals(2, total);
        }
        assertEquals(2, api.refundCalls.size());
        assertEquals("APPROVED", text("SELECT status FROM refunds WHERE id=?", first));
        assertEquals("APPROVED", text("SELECT status FROM refunds WHERE id=?", second));
    }
}
