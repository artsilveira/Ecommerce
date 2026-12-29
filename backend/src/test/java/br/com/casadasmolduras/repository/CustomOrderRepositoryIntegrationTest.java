package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.payment.MercadoPagoApi;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;

class CustomOrderRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("custom_orders_test");
    static final CheckoutSettings FEES = new CheckoutSettings(new BigDecimal("15.00"), new BigDecimal("25.00"));
    static final CustomOrderRepository orders = repository(FEES);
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
    static final CustomOrderPaymentRepository payments =
            new CustomOrderPaymentRepository(new br.com.casadasmolduras.payment.SimulatedPaymentGateway()) {
                @Override
                protected Connection open() throws SQLException {
                    return app();
                }
            };
    static long customer, other, actor;

    static Connection app() throws SQLException {
        return db.app();
    }

    static Connection owner() throws SQLException {
        return db.owner();
    }

    static CustomOrderRepository repository(CheckoutSettings settings) {
        return new CustomOrderRepository(settings) {
            @Override
            protected Connection open() throws SQLException {
                return app();
            }
        };
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        customer = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Bruno','bruno@exemplo.test','hash') RETURNING id");
        other = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Outra cliente','outra@exemplo.test','hash') RETURNING id");
        actor = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Operador','operador@exemplo.test','hash') RETURNING id");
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

    static void sql(String sql) throws SQLException {
        try (var c = owner();
                var s = c.createStatement()) {
            s.execute(sql);
        }
    }

    static long quote(long user) throws SQLException {
        sql("UPDATE quotes SET created_at=created_at-interval '2 days'");
        return quotes.create(
                        user,
                        UUID.randomUUID(),
                        new QuoteRequest(
                                "MIRROR",
                                new BigDecimal("50"),
                                new BigDecimal("70"),
                                "INTERNAL",
                                "Dourado",
                                false,
                                "Espelho para sala."))
                .quote()
                .id();
    }

    static void publish(long quote, int expected, String amount) throws SQLException {
        proposals.publish(
                actor,
                quote,
                new ProposalRequest(
                        expected,
                        "Espelho dourado 50 x 70 cm.",
                        List.of(new ProposalRequest.Component("Peça", new BigDecimal(amount))),
                        10));
    }

    static long proposed(String amount) throws SQLException {
        long id = quote(customer);
        publish(id, 0, amount);
        return id;
    }

    static ApprovalRequest pickup(int revision) {
        return new ApprovalRequest(revision, "PICKUP", "Bruno", null, null);
    }

    static ApprovalRequest delivery(int revision, String zone) {
        return new ApprovalRequest(revision, "DELIVERY", "Bruno", zone, "Rua das Flores, 10");
    }

    static CustomOrderRepository.Approval approve(long quote, ApprovalRequest request, UUID key) throws SQLException {
        return orders.approve(
                customer,
                quote,
                request,
                orders.review(customer, quote, request).reviewHash(),
                key);
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(ApiException.class, action::run);
        assertEquals(code, error.code());
    }

    @Test
    void approvalCreatesOneOrderWithDepositBalanceAndHistory() throws Exception {
        long id = proposed("206.50");
        var review = orders.review(customer, id, pickup(1));
        assertEquals(new BigDecimal("206.50"), review.total());
        assertEquals(new BigDecimal("103.25"), review.depositAmount());
        assertEquals(new BigDecimal("103.25"), review.balanceAmount());
        assertEquals("RESPONDED", quotes.findForCustomer(customer, id).status(), "Review does not write");
        UUID key = UUID.randomUUID();
        var created = orders.approve(customer, id, pickup(1), review.reviewHash(), key);
        assertFalse(created.replayed());
        var order = created.order();
        assertEquals("AWAITING_DEPOSIT", order.status());
        assertEquals(1, order.revisionNumber());
        assertEquals(10, order.productionDays());
        assertEquals(new BigDecimal("0.00"), order.shippingFee());
        assertEquals(new BigDecimal("103.25"), order.depositAmount());
        assertEquals("MIRROR", order.productType());
        assertEquals(1, order.history().size());
        assertNull(order.history().getFirst().previousStatus());
        assertNull(order.customer());
        assertEquals("APPROVED", quotes.findForCustomer(customer, id).status());
        var replay = orders.approve(customer, id, pickup(1), review.reviewHash(), key);
        assertTrue(replay.replayed());
        assertEquals(order.id(), replay.order().id());
        business(
                "IDEMPOTENCY_CONFLICT",
                () -> orders.approve(
                        customer,
                        id,
                        new ApprovalRequest(1, "PICKUP", "Outro nome", null, null),
                        review.reviewHash(),
                        key));
        business(
                "QUOTE_ALREADY_APPROVED",
                () -> orders.approve(customer, id, pickup(1), review.reviewHash(), UUID.randomUUID()));
        business("QUOTE_ALREADY_APPROVED", () -> orders.review(customer, id, pickup(1)));
        assertEquals(1, number("SELECT count(*) FROM custom_orders WHERE quote_id=?", id));
        assertEquals(order.id(), orders.findByKey(customer, key).id());
        assertEquals(order.id(), orders.findByQuoteForCustomer(customer, id).id());
        assertEquals("Bruno", orders.findForAdmin(order.id()).customer().name());
    }

    @Test
    void deliveryFeeIsPartOfTotalBeforeDeposit() throws Exception {
        long id = proposed("73.21");
        var order = approve(id, delivery(1, "CENTRAL"), UUID.randomUUID()).order();
        assertEquals(new BigDecimal("15.00"), order.shippingFee());
        assertEquals(new BigDecimal("88.21"), order.total());
        assertEquals(new BigDecimal("44.11"), order.depositAmount());
        assertEquals(new BigDecimal("44.10"), order.balanceAmount());
        assertEquals("Rua das Flores, 10", order.deliveryAddress());
        long neighborhoods = proposed("206.50");
        var far = approve(neighborhoods, delivery(1, "NEIGHBORHOODS"), UUID.randomUUID())
                .order();
        assertEquals(new BigDecimal("231.50"), far.total());
        assertEquals(new BigDecimal("115.75"), far.depositAmount());
    }

    @Test
    void concurrentApprovalsCreateOnlyOneOrder() throws Exception {
        long id = proposed("73.20");
        var start = new CountDownLatch(1);
        String hash = orders.review(customer, id, pickup(1)).reviewHash();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++)
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        orders.approve(customer, id, pickup(1), hash, UUID.randomUUID());
                        return "CREATED";
                    } catch (ApiException e) {
                        return e.code();
                    }
                }));
            start.countDown();
            List<String> results = new ArrayList<>();
            for (var future : futures) results.add(future.get());
            assertEquals(1, Collections.frequency(results, "CREATED"));
            assertEquals(5, Collections.frequency(results, "QUOTE_ALREADY_APPROVED"));
        }
        assertEquals(1, number("SELECT count(*) FROM custom_orders WHERE quote_id=?", id));
        long same = proposed("73.20");
        var key = UUID.randomUUID();
        var go = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<CustomOrderRepository.Approval>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                futures.add(pool.submit(() -> {
                    go.await();
                    return approve(same, pickup(1), key);
                }));
            go.countDown();
            Set<Long> ids = new HashSet<>();
            int created = 0;
            for (var future : futures) {
                var result = future.get();
                ids.add(result.order().id());
                if (!result.replayed()) created++;
            }
            assertEquals(1, created);
            assertEquals(1, ids.size());
        }
    }

    @Test
    void outdatedExpiredAndForeignProposalsAreRejected() throws Exception {
        long id = proposed("73.20");
        publish(id, 1, "80.00");
        business("PROPOSAL_REVISION_CHANGED", () -> orders.review(customer, id, pickup(1)));
        assertEquals(
                new BigDecimal("80.00"), orders.review(customer, id, pickup(2)).total());
        business("QUOTE_NOT_FOUND", () -> orders.review(other, id, pickup(2)));
        sql(
                "UPDATE quote_revisions SET created_at=statement_timestamp()-interval '8 days',valid_until=statement_timestamp()-interval '1 second' WHERE quote_id="
                        + id);
        business("PROPOSAL_EXPIRED", () -> orders.review(customer, id, pickup(2)));
        proposals.expire();
        assertEquals("EXPIRED", quotes.findForCustomer(customer, id).status());
        business("PROPOSAL_EXPIRED", () -> approve(id, pickup(2), UUID.randomUUID()));
        long received = quote(customer);
        business("QUOTE_NOT_APPROVABLE", () -> orders.review(customer, received, pickup(1)));
        long cancelled = proposed("10.00");
        sql("UPDATE quotes SET status='CANCELLED',cancellation_reason='Desistência' WHERE id=" + cancelled);
        business("QUOTE_NOT_APPROVABLE", () -> orders.review(customer, cancelled, pickup(1)));
        assertEquals(
                0, number("SELECT count(*) FROM custom_orders WHERE quote_id IN (?,?,?)", id, received, cancelled));
    }

    @Test
    void changedTermsBetweenReviewAndApprovalAreRejected() throws Exception {
        long id = proposed("73.20");
        String hash = orders.review(customer, id, delivery(1, "CENTRAL")).reviewHash();
        var newFees = repository(new CheckoutSettings(new BigDecimal("18.00"), new BigDecimal("25.00")));
        business(
                "APPROVAL_CHANGED",
                () -> newFees.approve(customer, id, delivery(1, "CENTRAL"), hash, UUID.randomUUID()));
        business("APPROVAL_CHANGED", () -> orders.approve(customer, id, pickup(1), hash, UUID.randomUUID()));
        assertEquals("RESPONDED", quotes.findForCustomer(customer, id).status());
    }

    @Test
    void orderAndQuoteApprovalRollBackTogether() throws Exception {
        long id = proposed("73.20");
        sql(
                "CREATE FUNCTION reject_quote_approval() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.id=" + id
                        + " AND NEW.status='APPROVED' THEN RAISE EXCEPTION 'INJECTED_APPROVAL_FAILURE'; END IF; RETURN NEW; END $$; CREATE TRIGGER reject_quote_approval BEFORE UPDATE ON public.quotes FOR EACH ROW EXECUTE FUNCTION reject_quote_approval()");
        try {
            var error = assertThrows(SQLException.class, () -> approve(id, pickup(1), UUID.randomUUID()));
            assertEquals("P0001", error.getSQLState());
            assertEquals(0, number("SELECT count(*) FROM custom_orders WHERE quote_id=?", id));
            assertEquals("RESPONDED", quotes.findForCustomer(customer, id).status());
        } finally {
            sql("DROP TRIGGER reject_quote_approval ON public.quotes; DROP FUNCTION reject_quote_approval()");
        }
        assertEquals(
                "AWAITING_DEPOSIT",
                approve(id, pickup(1), UUID.randomUUID()).order().status());
    }

    @Test
    void listingsAreScopedAndRuntimeRoleCannotRewriteOrders() throws Exception {
        long movements = stockMovements();
        long foreign = quote(other);
        publish(foreign, 0, "50.00");
        var request = pickup(1);
        var foreignOrder = orders.approve(
                        other,
                        foreign,
                        new ApprovalRequest(1, "PICKUP", "Outra", null, null),
                        orders.review(other, foreign, new ApprovalRequest(1, "PICKUP", "Outra", null, null))
                                .reviewHash(),
                        UUID.randomUUID())
                .order();
        long mine = proposed("60.00");
        var own = approve(mine, request, UUID.randomUUID()).order();
        var customerPage = orders.listForCustomer(customer, 1);
        assertTrue(customerPage.items().stream().noneMatch(item -> item.id() == foreignOrder.id()));
        assertTrue(customerPage.items().stream().anyMatch(item -> item.id() == own.id()));
        business("CUSTOM_ORDER_NOT_FOUND", () -> orders.findForCustomer(customer, foreignOrder.id()));
        business("CUSTOM_ORDER_NOT_FOUND", () -> orders.findByQuoteForCustomer(customer, foreign));
        var admin = orders.listForAdmin("AWAITING_DEPOSIT", 1);
        assertTrue(admin.items().stream().anyMatch(item -> item.id() == foreignOrder.id()));
        assertNotNull(admin.items().getFirst().customer());
        assertTrue(orders.listForAdmin("COMPLETED", 1).items().stream()
                .allMatch(item -> item.status().equals("COMPLETED")));
        for (String privilege : List.of("UPDATE", "DELETE"))
            assertEquals(
                    0,
                    number("SELECT CASE WHEN has_table_privilege('ecommerce_app','public.custom_orders','" + privilege
                            + "') THEN 1 ELSE 0 END"));
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_column_privilege('ecommerce_app','public.custom_orders','status','INSERT') THEN 1 ELSE 0 END"));
        assertEquals(movements, stockMovements());
    }

    static long stockMovements() throws SQLException {
        if (number(
                        "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name='stock_movements'")
                == 0) return 0;
        return number("SELECT count(*) FROM public.stock_movements");
    }

    static CustomOrderPaymentRepository.Submission pay(long order, String outcome, UUID key) throws SQLException {
        return payments.simulate(customer, order, key, new PaymentRequest("PIX", outcome));
    }

    static CustomOrder move(long order, String from, String to) throws SQLException {
        return orders.transition(
                        actor,
                        order,
                        UUID.randomUUID(),
                        new CustomOrderTransitionRequest(from, to, "Etapa registrada pela loja."))
                .order();
    }

    @Test
    void pickupJourneyChargesDepositThenBalanceAndCompletes() throws Exception {
        long quote = proposed("206.50");
        long id = approve(quote, pickup(1), UUID.randomUUID()).order().id();
        var declined = pay(id, "DECLINED", UUID.randomUUID());
        assertEquals("DECLINED", declined.payment().status());
        assertEquals("SIMULATED_DECLINE", declined.payment().failureCode());
        assertEquals("AWAITING_DEPOSIT", declined.order().status());
        UUID key = UUID.randomUUID();
        var deposit = pay(id, "APPROVED", key);
        assertEquals("DEPOSIT", deposit.payment().installment());
        assertEquals(new BigDecimal("103.25"), deposit.payment().amount());
        assertEquals("IN_PRODUCTION", deposit.order().status());
        assertNotNull(deposit.order().productionStartedAt());
        assertNotNull(deposit.order().expectedReadyDate());
        assertTrue(pay(id, "APPROVED", key).replayed());
        business(
                "PAYMENT_IDEMPOTENCY_CONFLICT",
                () -> payments.simulate(customer, id, key, new PaymentRequest("CARD", "APPROVED")));
        business("CUSTOM_ORDER_NOT_PAYABLE", () -> pay(id, "APPROVED", UUID.randomUUID()));
        business(
                "CUSTOM_ORDER_NOT_FOUND",
                () -> payments.simulate(other, id, UUID.randomUUID(), new PaymentRequest("PIX", "APPROVED")));
        assertEquals(List.of("AWAITING_BALANCE"), orders.findForAdmin(id).allowedTransitions());
        assertEquals(
                "AWAITING_BALANCE",
                move(id, "IN_PRODUCTION", "AWAITING_BALANCE").status());
        assertTrue(orders.findForAdmin(id).allowedTransitions().isEmpty());
        var balance = pay(id, "APPROVED", UUID.randomUUID());
        assertEquals("BALANCE", balance.payment().installment());
        assertEquals(new BigDecimal("103.25"), balance.payment().amount());
        assertEquals("READY_FOR_PICKUP", balance.order().status());
        var done = move(id, "READY_FOR_PICKUP", "COMPLETED");
        assertEquals("COMPLETED", done.status());
        assertEquals(5, done.history().size());
        assertEquals(3, done.payments().size());
        assertEquals(
                2,
                number("SELECT count(*) FROM custom_order_payments WHERE custom_order_id=? AND status='APPROVED'", id));
        assertEquals(3, payments.list(customer, id).size());
    }

    @Test
    void fullDepositDeliveryOrderSkipsBalance() throws Exception {
        var full = new ProposalRepository(new ProposalSettings(7, new BigDecimal("100.00"))) {
            @Override
            protected Connection open() throws SQLException {
                return app();
            }
        };
        long quote = quote(customer);
        full.publish(
                actor,
                quote,
                new ProposalRequest(
                        0,
                        "Moldura sob medida.",
                        List.of(new ProposalRequest.Component("Peça", new BigDecimal("80.00"))),
                        5));
        var order = approve(quote, delivery(1, "CENTRAL"), UUID.randomUUID()).order();
        assertEquals(new BigDecimal("95.00"), order.depositAmount());
        assertEquals(new BigDecimal("0.00"), order.balanceAmount());
        assertEquals(
                "IN_PRODUCTION",
                pay(order.id(), "APPROVED", UUID.randomUUID()).order().status());
        business("INVALID_CUSTOM_ORDER_TRANSITION", () -> move(order.id(), "IN_PRODUCTION", "AWAITING_BALANCE"));
        move(order.id(), "IN_PRODUCTION", "READY_FOR_DELIVERY");
        move(order.id(), "READY_FOR_DELIVERY", "OUT_FOR_DELIVERY");
        assertEquals(
                "COMPLETED", move(order.id(), "OUT_FOR_DELIVERY", "COMPLETED").status());
        business("CUSTOM_ORDER_NOT_PAYABLE", () -> pay(order.id(), "APPROVED", UUID.randomUUID()));
    }

    @Test
    void transitionsAreAuditedIdempotentAndRequirePayments() throws Exception {
        long id =
                approve(proposed("73.20"), pickup(1), UUID.randomUUID()).order().id();
        business("INVALID_CUSTOM_ORDER_TRANSITION", () -> move(id, "AWAITING_DEPOSIT", "IN_PRODUCTION"));
        sql("UPDATE custom_orders SET status='IN_PRODUCTION' WHERE id=" + id);
        business("CUSTOM_ORDER_PAYMENT_REQUIRED", () -> move(id, "IN_PRODUCTION", "AWAITING_BALANCE"));
        sql("UPDATE custom_orders SET status='AWAITING_DEPOSIT' WHERE id=" + id);
        pay(id, "APPROVED", UUID.randomUUID());
        business("CUSTOM_ORDER_STATUS_CHANGED", () -> move(id, "AWAITING_BALANCE", "READY_FOR_PICKUP"));
        UUID key = UUID.randomUUID();
        var request = new CustomOrderTransitionRequest("IN_PRODUCTION", "AWAITING_BALANCE", "Produção concluída.");
        assertFalse(orders.transition(actor, id, key, request).replayed());
        assertTrue(orders.transition(actor, id, key, request).replayed());
        business(
                "TRANSITION_IDEMPOTENCY_CONFLICT",
                () -> orders.transition(
                        actor,
                        id,
                        key,
                        new CustomOrderTransitionRequest("IN_PRODUCTION", "AWAITING_BALANCE", "Outro motivo.")));
        assertTrue(orders.findTransition(actor, id, key).replayed());
        business("TRANSITION_NOT_FOUND", () -> orders.findTransition(customer, id, key));
        sql("UPDATE custom_orders SET status='READY_FOR_PICKUP' WHERE id=" + id);
        business("CUSTOM_ORDER_PAYMENT_REQUIRED", () -> move(id, "READY_FOR_PICKUP", "COMPLETED"));
        assertEquals("Operador", orders.findForAdmin(id).history().get(2).performedBy());
    }

    @Test
    void concurrentDepositPaymentsApproveOnce() throws Exception {
        long id =
                approve(proposed("73.20"), pickup(1), UUID.randomUUID()).order().id();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++)
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        pay(id, "APPROVED", UUID.randomUUID());
                        return "PAID";
                    } catch (ApiException e) {
                        return e.code();
                    }
                }));
            start.countDown();
            List<String> results = new ArrayList<>();
            for (var future : futures) results.add(future.get());
            assertEquals(1, Collections.frequency(results, "PAID"));
            assertEquals(5, Collections.frequency(results, "CUSTOM_ORDER_NOT_PAYABLE"));
        }
        assertEquals(1, number("SELECT count(*) FROM custom_order_payments WHERE custom_order_id=?", id));
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_column_privilege('ecommerce_app','public.custom_orders','total','UPDATE') THEN 1 ELSE 0 END"));
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_table_privilege('ecommerce_app','public.custom_order_payments','UPDATE') THEN 1 ELSE 0 END"));
    }

    static class FakeMercadoPago implements MercadoPagoApi {
        final List<Payment> payments = new CopyOnWriteArrayList<>();
        final List<PreferenceRequest> preferences = new ArrayList<>();

        @Override
        public String createPreference(PreferenceRequest request) {
            preferences.add(request);
            return "https://www.mercadopago.com.br/checkout/v1/redirect?pref_id=teste";
        }

        @Override
        public Refund refund(String paymentId, BigDecimal amount, String idempotencyKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Refund refund(String paymentId, String refundId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Payment payment(String id) {
            return payments.stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
        }

        @Override
        public List<Payment> search(String externalReference) {
            return payments.stream()
                    .filter(p -> externalReference.equals(p.externalReference()))
                    .toList();
        }

        String add(String status, String reference, String amount) {
            String id = String.valueOf(NEXT_PAYMENT.getAndIncrement());
            payments.add(new Payment(
                    id,
                    status,
                    status.equals("approved") ? "accredited" : "cc_rejected_other_reason",
                    reference,
                    new BigDecimal(amount),
                    "BRL",
                    "credit_card",
                    "master"));
            return id;
        }
    }

    static final PaymentAlertRepository alerts = new PaymentAlertRepository() {
        @Override
        protected Connection open() throws SQLException {
            return app();
        }
    };

    static final AtomicLong NEXT_PAYMENT = new AtomicLong(System.currentTimeMillis() * 1000);

    static MercadoPagoCheckout checkout(FakeMercadoPago api) {
        return new MercadoPagoCheckout(api, null, null, payments, orders, alerts, "http://127.0.0.1:5173");
    }

    @Test
    void mercadoPagoPaysDepositAndBalanceOnlyWithMatchingApprovedPayments() throws Exception {
        var api = new FakeMercadoPago();
        var checkout = checkout(api);
        long id = approve(proposed("206.50"), pickup(1), UUID.randomUUID())
                .order()
                .id();
        String deposit = "encomenda-" + id + "-sinal", balance = "encomenda-" + id + "-saldo";

        assertTrue(checkout.startCustom(customer, id).startsWith("https://"));
        var preference = api.preferences.getFirst();
        assertEquals(deposit, preference.reference());
        assertEquals(new BigDecimal("103.25"), preference.amount());
        assertEquals("http://127.0.0.1:5173/pagamento/encomenda/" + id, preference.returnUrl());
        assertEquals("Sinal da encomenda #" + id + " - Casa das Molduras", preference.title());
        business("CUSTOM_ORDER_NOT_FOUND", () -> checkout.startCustom(other, id));
        business("CUSTOM_ORDER_NOT_FOUND", () -> checkout.syncCustom(other, id));

        checkout.notified(api.add("rejected", deposit, "103.25"));
        checkout.notified(api.add("approved", deposit, "10.00"));
        checkout.notified(api.add("approved", balance, "103.25"));
        checkout.notified(api.add("pending", deposit, "103.25"));
        checkout.notified(api.add("approved", "encomenda-" + id, "103.25"));
        var afterNoise = orders.findForCustomer(customer, id);
        assertEquals("AWAITING_DEPOSIT", afterNoise.status());
        assertEquals(1, afterNoise.payments().size());
        assertEquals("DECLINED", afterNoise.payments().getFirst().status());
        assertEquals("MERCADO_PAGO", afterNoise.payments().getFirst().provider());

        String paid = api.add("approved", deposit, "103.25");
        var synced = checkout.syncCustom(customer, id);
        assertEquals("IN_PRODUCTION", synced.status());
        assertNotNull(synced.productionStartedAt());
        assertEquals(2, synced.payments().size());
        assertEquals("CARD", synced.payments().getFirst().paymentMethod());
        checkout.notified(paid);
        checkout.syncCustom(customer, id);
        checkout.notified(api.add("approved", deposit, "103.25"));
        assertEquals(2, payments.list(customer, id).size());
        assertEquals(
                "Sinal aprovado pelo Mercado Pago; produção iniciada.",
                orders.findForAdmin(id).history().getLast().reason());
        business("CUSTOM_ORDER_NOT_PAYABLE", () -> checkout.startCustom(customer, id));

        move(id, "IN_PRODUCTION", "AWAITING_BALANCE");
        checkout.startCustom(customer, id);
        assertEquals(balance, api.preferences.getLast().reference());
        assertEquals(
                "Saldo da encomenda #" + id + " - Casa das Molduras",
                api.preferences.getLast().title());
        api.add("approved", balance, "103.25");
        var ready = checkout.syncCustom(customer, id);
        assertEquals("READY_FOR_PICKUP", ready.status());
        assertEquals(3, ready.payments().size());
        assertEquals(
                2,
                number(
                        "SELECT count(*) FROM custom_order_payments WHERE custom_order_id=? AND provider='MERCADO_PAGO' AND status='APPROVED'",
                        id));
        assertEquals("COMPLETED", move(id, "READY_FOR_PICKUP", "COMPLETED").status());
        assertEquals(
                List.of("AMOUNT_MISMATCH", "DUPLICATE_PAYMENT", "DUPLICATE_PAYMENT"),
                alerts.list(false).stream()
                        .filter(a -> Long.valueOf(id).equals(a.customOrderId()))
                        .sorted(Comparator.comparingLong(PaymentAlert::id))
                        .map(PaymentAlert::kind)
                        .toList());
    }

    @Test
    void concurrentMercadoPagoNotificationsRecordThePaymentOnce() throws Exception {
        var api = new FakeMercadoPago();
        var checkout = checkout(api);
        long id =
                approve(proposed("80.00"), pickup(1), UUID.randomUUID()).order().id();
        String paid = api.add("approved", "encomenda-" + id + "-sinal", "40.00");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++)
                futures.add(pool.submit(() -> {
                    start.await();
                    checkout.notified(paid);
                    return null;
                }));
            start.countDown();
            for (var future : futures) future.get();
        }
        assertEquals("IN_PRODUCTION", orders.findForCustomer(customer, id).status());
        assertEquals(1, number("SELECT count(*) FROM custom_order_payments WHERE custom_order_id=?", id));
        assertEquals(2, number("SELECT count(*) FROM custom_order_history WHERE custom_order_id=?", id));
    }
}
