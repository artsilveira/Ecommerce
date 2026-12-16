package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.CheckoutRequest;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.payment.MercadoPagoApi;
import br.com.casadasmolduras.payment.UnavailablePaymentGateway;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
    static final MercadoPagoCheckout checkout =
            new MercadoPagoCheckout(api, payments, orders, null, null, "http://127.0.0.1:5173");
    static final long RUN = System.currentTimeMillis() * 1000;
    static long ana, bruno, product;

    static class FakeApi implements MercadoPagoApi {
        final List<Payment> payments = new ArrayList<>();
        PreferenceRequest preference;
        boolean down;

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

    @BeforeEach
    void reset() throws SQLException {
        api.payments.clear();
        api.down = false;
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
}
