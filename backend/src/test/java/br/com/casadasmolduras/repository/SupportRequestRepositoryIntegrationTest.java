package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.payment.SimulatedPaymentGateway;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class SupportRequestRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("support_requests_test");
    static final CheckoutSettings FEES = new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"));
    static final SupportRequestRepository support = new SupportRequestRepository() {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static final OrderRepository orderRepository = new OrderRepository(FEES) {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static final AdminOrderRepository adminOrders = new AdminOrderRepository(orderRepository) {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static final CustomOrderRepository customOrders = new CustomOrderRepository(FEES) {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static final CustomOrderPaymentRepository customPayments =
            new CustomOrderPaymentRepository(new SimulatedPaymentGateway()) {
                @Override
                protected Connection open() throws SQLException {
                    return app();
                }
            };
    static final ProposalRepository proposals =
            new ProposalRepository(new ProposalSettings(7, new BigDecimal("50.00"))) {
                @Override
                protected Connection open() throws SQLException {
                    return app();
                }
            };
    static final QuoteRepository quotes = new QuoteRepository() {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };
    static long customer, other, actor, product;

    static Connection app() throws SQLException {
        return db.app();
    }

    static Connection owner() throws SQLException {
        return db.owner();
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        customer = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Carla','carla@exemplo.test','hash') RETURNING id");
        other = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Davi','davi@exemplo.test','hash') RETURNING id");
        actor = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Administração','loja@exemplo.test','hash') RETURNING id");
        long category = number("INSERT INTO categories(name,slug) VALUES ('Molduras','molduras') RETURNING id");
        product = number(
                "INSERT INTO products(category_id,name,slug,description,material) VALUES (?,'Moldura Lisboa','moldura-lisboa','Texto.','Pinus') RETURNING id",
                category);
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
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity) VALUES (?,?,30,40,'INTERNAL','Natural',89.90,?) RETURNING id",
                product,
                "SKU-" + UUID.randomUUID(),
                stock);
    }

    static long order(long user, String status, long variant, int quantity) throws SQLException {
        BigDecimal total = new BigDecimal("89.90").multiply(BigDecimal.valueOf(quantity));
        long id = number(
                "INSERT INTO orders(user_id,status,fulfillment_method,recipient_name,subtotal,shipping_fee,total,idempotency_key,request_hash) VALUES (?,?,'PICKUP','Carla',?,0,?,?,?) RETURNING id",
                user,
                status,
                total,
                total,
                UUID.randomUUID(),
                "a".repeat(64));
        sql(
                "INSERT INTO order_items(order_id,product_variant_id,product_name,sku,material,finish,width_cm,height_cm,measurement_reference,quantity,unit_price) VALUES (?,?,'Moldura Lisboa','SKU','Madeira','Natural',30,40,'INTERNAL',?,89.90)",
                id,
                variant,
                quantity);
        if (status.equals("PENDING_PAYMENT"))
            sql("UPDATE product_variants SET reserved_quantity=reserved_quantity+? WHERE id=?", quantity, variant);
        if (!status.equals("PENDING_PAYMENT"))
            sql(
                    "INSERT INTO payment_attempts(order_id,payment_method,status,amount,idempotency_key,request_hash) VALUES (?,'PIX','APPROVED',?,?,?)",
                    id,
                    total,
                    UUID.randomUUID(),
                    "b".repeat(64));
        if (status.equals("COMPLETED"))
            sql(
                    "INSERT INTO order_history(order_id,previous_status,new_status,reason,operation_key) VALUES (?,'READY_FOR_PICKUP','COMPLETED','Retirado.',?)",
                    id,
                    UUID.randomUUID());
        return id;
    }

    static long stock(long variant) throws SQLException {
        return number("SELECT stock_quantity FROM product_variants WHERE id=?", variant);
    }

    static SupportRequestRepository.Result open(long user, Long order, Long custom, String type, UUID key)
            throws SQLException {
        return support.create(
                user, key, new SupportRequestSubmission(order, custom, type, "A moldura chegou com o vidro trincado."));
    }

    static SupportDecision refund(String expected, boolean restock) {
        return new SupportDecision(expected, "RESOLVED", "Reembolso integral aprovado.", true, restock);
    }

    static long customOrder(boolean paid) throws SQLException {
        long quote = quotes.create(
                        customer,
                        UUID.randomUUID(),
                        new QuoteRequest(
                                "MIRROR",
                                new BigDecimal("50"),
                                new BigDecimal("70"),
                                "INTERNAL",
                                "Dourado",
                                false,
                                "Espelho."))
                .quote()
                .id();
        proposals.publish(
                actor,
                quote,
                new ProposalRequest(
                        0,
                        "Espelho dourado.",
                        List.of(new ProposalRequest.Component("Peça", new BigDecimal("206.50"))),
                        10));
        var request = new ApprovalRequest(1, "PICKUP", "Carla", null, null);
        long id = customOrders
                .approve(
                        customer,
                        quote,
                        request,
                        customOrders.review(customer, quote, request).reviewHash(),
                        UUID.randomUUID())
                .order()
                .id();
        if (paid) customPayments.simulate(customer, id, UUID.randomUUID(), new PaymentRequest("PIX", "APPROVED"));
        return id;
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(ApiException.class, action::run);
        assertEquals(code, error.code());
    }

    @Test
    void adminCancelsPaidOrderWithRefundAndRestockOnce() throws Exception {
        long variant = variant(5), id = order(customer, "CONFIRMED", variant, 2);
        UUID key = UUID.randomUUID();
        var request = new OrderCancellationRequest("CONFIRMED", "Cliente desistiu antes da preparação.");
        var cancelled = adminOrders.cancel(actor, id, key, request);
        assertFalse(cancelled.replayed());
        assertEquals("CANCELLED", cancelled.detail().order().status());
        assertEquals(1, cancelled.detail().refunds().size());
        assertEquals(
                new BigDecimal("179.80"),
                cancelled.detail().refunds().getFirst().amount());
        assertEquals(7, stock(variant));
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM stock_movements WHERE order_id=? AND movement_type='RETURN' AND stock_delta=2",
                        id));
        assertEquals("CONFIRMED", cancelled.detail().history().getLast().previousStatus());
        assertTrue(adminOrders.cancel(actor, id, key, request).replayed());
        assertEquals(7, stock(variant));
        assertTrue(adminOrders.findByKey(actor, id, key).replayed());
        business(
                "CANCELLATION_IDEMPOTENCY_CONFLICT",
                () -> adminOrders.cancel(actor, id, key, new OrderCancellationRequest("CONFIRMED", "Outro motivo.")));
        business("ORDER_STATUS_CHANGED", () -> adminOrders.cancel(actor, id, UUID.randomUUID(), request));
        long preparing = order(customer, "PREPARING", variant, 1);
        business(
                "ORDER_NOT_CANCELLABLE",
                () -> adminOrders.cancel(
                        actor, preparing, UUID.randomUUID(), new OrderCancellationRequest("PREPARING", "Tentativa.")));
        assertEquals(1, orderRepository.refunds(customer, id).size());
        business("ORDER_NOT_FOUND", () -> orderRepository.refunds(other, id));
    }

    @Test
    void requestsFollowEligibilityAndOneOpenPerItem() throws Exception {
        long variant = variant(10);
        long pending = order(customer, "PENDING_PAYMENT", variant, 1),
                confirmed = order(customer, "CONFIRMED", variant, 1),
                completed = order(customer, "COMPLETED", variant, 1),
                old = order(customer, "COMPLETED", variant, 1);
        sql("UPDATE order_history SET created_at=now()-interval '31 days' WHERE order_id=?", old);
        business("SUPPORT_REQUEST_NOT_ALLOWED", () -> open(customer, pending, null, "CANCELLATION", UUID.randomUUID()));
        business("SUPPORT_REQUEST_NOT_ALLOWED", () -> open(customer, confirmed, null, "CHANGE", UUID.randomUUID()));
        business("SUPPORT_REQUEST_NOT_ALLOWED", () -> open(customer, confirmed, null, "DAMAGE", UUID.randomUUID()));
        business("SUPPORT_REQUEST_NOT_ALLOWED", () -> open(customer, old, null, "EXCHANGE", UUID.randomUUID()));
        business("ORDER_NOT_FOUND", () -> open(other, completed, null, "EXCHANGE", UUID.randomUUID()));
        UUID key = UUID.randomUUID();
        var created = open(customer, completed, null, "EXCHANGE", key);
        assertFalse(created.replayed());
        assertEquals("OPEN", created.request().status());
        assertNull(created.request().customer());
        assertTrue(open(customer, completed, null, "EXCHANGE", key).replayed());
        business(
                "IDEMPOTENCY_CONFLICT",
                () -> support.create(
                        customer, key, new SupportRequestSubmission(completed, null, "OTHER", "Outro texto.")));
        business("SUPPORT_REQUEST_ALREADY_OPEN", () -> open(customer, completed, null, "DAMAGE", UUID.randomUUID()));
        assertEquals(created.request().id(), support.findByKey(customer, key).id());
        business(
                "SUPPORT_REQUEST_NOT_FOUND",
                () -> support.findForCustomer(other, created.request().id()));
        assertEquals(
                "Carla", support.findForAdmin(created.request().id()).customer().name());
        assertTrue(support.listForCustomer(customer, 1).items().stream().allMatch(item -> item.customer() == null));
        assertTrue(support.listForAdmin("OPEN", 1).items().stream()
                .anyMatch(item -> item.id() == created.request().id()));
        assertTrue(support.listForCustomer(other, 1).items().isEmpty());
        long cancellation = open(customer, confirmed, null, "CANCELLATION", UUID.randomUUID())
                .request()
                .id();
        assertEquals(
                "UNDER_REVIEW", support.review(actor, cancellation).request().status());
        assertTrue(support.review(actor, cancellation).replayed());
    }

    @Test
    void damageRefundKeepsDamagedPieceOutOfStock() throws Exception {
        long variant = variant(3), id = order(customer, "COMPLETED", variant, 1);
        long request =
                open(customer, id, null, "DAMAGE", UUID.randomUUID()).request().id();
        support.review(actor, request);
        business(
                "RESTOCK_NOT_ALLOWED",
                () -> support.decide(actor, request, UUID.randomUUID(), refund("UNDER_REVIEW", true)));
        business(
                "SUPPORT_REQUEST_STATUS_CHANGED",
                () -> support.decide(actor, request, UUID.randomUUID(), refund("OPEN", false)));
        UUID key = UUID.randomUUID();
        var decided = support.decide(actor, request, key, refund("UNDER_REVIEW", false));
        assertFalse(decided.replayed());
        assertEquals("RESOLVED", decided.request().status());
        assertEquals("Administração", decided.request().resolvedBy());
        assertEquals("COMPLETED", decided.request().target().status());
        assertEquals(new BigDecimal("89.90"), decided.request().target().refunded());
        assertEquals(request, decided.request().refunds().getFirst().supportRequestId());
        assertEquals(3, stock(variant));
        assertTrue(support.decide(actor, request, key, refund("UNDER_REVIEW", false))
                .replayed());
        business(
                "DECISION_IDEMPOTENCY_CONFLICT",
                () -> support.decide(
                        actor,
                        request,
                        key,
                        new SupportDecision("UNDER_REVIEW", "REJECTED", "Outra decisão.", false, false)));
        business(
                "SUPPORT_REQUEST_CLOSED",
                () -> support.decide(actor, request, UUID.randomUUID(), refund("UNDER_REVIEW", false)));
        assertTrue(support.findDecision(actor, request, key).replayed());
        business("DECISION_NOT_FOUND", () -> support.findDecision(customer, request, key));
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM refunds r JOIN payment_attempts p ON p.id=r.payment_attempt_id WHERE p.order_id=?",
                        id));
        long next =
                open(customer, id, null, "OTHER", UUID.randomUUID()).request().id();
        business("NOTHING_TO_REFUND", () -> support.decide(actor, next, UUID.randomUUID(), refund("OPEN", false)));
        var rejected = support.decide(
                actor,
                next,
                UUID.randomUUID(),
                new SupportDecision("OPEN", "REJECTED", "Pagamento já reembolsado.", false, false));
        assertEquals("REJECTED", rejected.request().status());
        assertEquals(1, rejected.request().refunds().size());
    }

    @Test
    void cancellationDuringPreparationRefundsAndRestocksByDecision() throws Exception {
        long variant = variant(4), id = order(customer, "PREPARING", variant, 2);
        long request = open(customer, id, null, "CANCELLATION", UUID.randomUUID())
                .request()
                .id();
        var decided = support.decide(actor, request, UUID.randomUUID(), refund("OPEN", true));
        assertEquals("CANCELLED", decided.request().target().status());
        assertEquals(6, stock(variant));
        assertEquals("CANCELLED", adminOrders.find(id).order().status());
        assertTrue(
                adminOrders.find(id).history().getLast().reason().startsWith("Solicitação de atendimento #" + request));
    }

    @Test
    void customOrdersCancelBeforeDepositOrRefundAfterAnalysis() throws Exception {
        long unpaid = customOrder(false);
        business("SUPPORT_REQUEST_NOT_ALLOWED", () -> open(customer, null, unpaid, "CANCELLATION", UUID.randomUUID()));
        assertEquals("CANCELLED", customOrders.cancel(customer, unpaid).status());
        assertEquals("CANCELLED", customOrders.cancel(customer, unpaid).status());
        business("CUSTOM_ORDER_NOT_FOUND", () -> customOrders.cancel(other, unpaid));
        long adminCancelled = customOrder(false);
        assertEquals(
                List.of("CANCELLED"), customOrders.findForAdmin(adminCancelled).allowedTransitions());
        assertEquals(
                "CANCELLED",
                customOrders
                        .transition(
                                actor,
                                adminCancelled,
                                UUID.randomUUID(),
                                new CustomOrderTransitionRequest(
                                        "AWAITING_DEPOSIT", "CANCELLED", "Cliente pediu por telefone."))
                        .order()
                        .status());
        long paid = customOrder(true);
        business("CUSTOM_ORDER_NOT_CANCELLABLE", () -> customOrders.cancel(customer, paid));
        business("SUPPORT_REQUEST_NOT_ALLOWED", () -> open(customer, null, paid, "EXCHANGE", UUID.randomUUID()));
        long request = open(customer, null, paid, "CANCELLATION", UUID.randomUUID())
                .request()
                .id();
        business("RESTOCK_NOT_ALLOWED", () -> support.decide(actor, request, UUID.randomUUID(), refund("OPEN", true)));
        var decided = support.decide(actor, request, UUID.randomUUID(), refund("OPEN", false));
        assertEquals("CANCELLED", decided.request().target().status());
        assertEquals(new BigDecimal("103.25"), decided.request().target().refunded());
        var order = customOrders.findForCustomer(customer, paid);
        assertEquals("CANCELLED", order.status());
        assertEquals(1, order.refunds().size());
        assertEquals("IN_PRODUCTION", order.history().getLast().previousStatus());
        business(
                "CUSTOM_ORDER_NOT_PAYABLE",
                () -> customPayments.simulate(
                        customer, paid, UUID.randomUUID(), new PaymentRequest("PIX", "APPROVED")));
    }

    @Test
    void concurrentDecisionsRefundOnce() throws Exception {
        long variant = variant(2), id = order(customer, "CONFIRMED", variant, 1);
        long request = open(customer, id, null, "CANCELLATION", UUID.randomUUID())
                .request()
                .id();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++)
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        support.decide(actor, request, UUID.randomUUID(), refund("OPEN", true));
                        return "DONE";
                    } catch (ApiException e) {
                        return e.code();
                    }
                }));
            start.countDown();
            List<String> results = new ArrayList<>();
            for (var future : futures) results.add(future.get());
            assertEquals(1, Collections.frequency(results, "DONE"));
            assertEquals(5, Collections.frequency(results, "SUPPORT_REQUEST_CLOSED"));
        }
        assertEquals(
                1,
                number(
                        "SELECT count(*) FROM refunds r JOIN payment_attempts p ON p.id=r.payment_attempt_id WHERE p.order_id=?",
                        id));
        assertEquals(3, stock(variant));
        for (String table : List.of("refunds", "support_requests"))
            assertEquals(
                    0,
                    number(
                            "SELECT CASE WHEN has_table_privilege('ecommerce_app',?,'DELETE') THEN 1 ELSE 0 END",
                            "public." + table));
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_table_privilege('ecommerce_app','public.refunds','UPDATE') THEN 1 ELSE 0 END"));
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_column_privilege('ecommerce_app','public.support_requests','description','UPDATE') THEN 1 ELSE 0 END"));
    }
}
