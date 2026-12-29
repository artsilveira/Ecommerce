package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.StoreNotificationSettings;
import br.com.casadasmolduras.mail.EmailMessage;
import br.com.casadasmolduras.mail.Mailer;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;

class StoreNotificationsIntegrationTest {
    static final TestDatabase db = new TestDatabase("store_notifications_test");
    static final List<EmailMessage> sent = new ArrayList<>();
    static boolean failing;
    static final Mailer mailer = message -> {
        if (failing) throw new IOException("fora do ar");
        sent.add(message);
    };
    static final StoreNotifications notifications =
            new StoreNotifications(
                    mailer, new StoreNotificationSettings("loja@exemplo.test", "https://loja.exemplo.test/")) {
                @Override
                protected Connection open() throws SQLException {
                    return db.app();
                }
            };
    static long customer, variant;

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        customer = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Ana Teste',?,'hash') RETURNING id",
                "ana-" + UUID.randomUUID() + "@exemplo.test");
        long category = number(
                "INSERT INTO categories(name,slug) VALUES ('Molduras',?) RETURNING id",
                "molduras-" + UUID.randomUUID());
        long product = number(
                "INSERT INTO products(category_id,name,slug,description,material,is_active) VALUES (?,'Moldura Maresia',?,'Teste','Madeira',true) RETURNING id",
                category,
                "maresia-" + UUID.randomUUID());
        variant = number(
                "INSERT INTO product_variants(product_id,sku,width_cm,height_cm,measurement_reference,finish,price,stock_quantity) VALUES (?,?,30,40.5,'INTERNAL','Natural',89.90,5) RETURNING id",
                product,
                "MARESIA-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
    }

    @BeforeEach
    void clean() throws Exception {
        sent.clear();
        failing = false;
        update("UPDATE store_notifications SET sent_at = statement_timestamp() WHERE sent_at IS NULL");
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

    static void update(String sql, Object... args) throws SQLException {
        try (var c = db.owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            s.executeUpdate();
        }
    }

    static long paidOrder(String fulfillment) throws SQLException {
        boolean delivery = fulfillment.equals("DELIVERY");
        long order = number(
                "INSERT INTO orders(user_id,status,fulfillment_method,recipient_name,delivery_address,delivery_zone,subtotal,shipping_fee,total,idempotency_key,request_hash) VALUES (?,'CONFIRMED',?,'Ana Teste',?,?,179.80,?,?,?,repeat('a',64)) RETURNING id",
                customer,
                fulfillment,
                delivery ? "Rua das Flores, 10" : null,
                delivery ? "CENTRAL" : null,
                new java.math.BigDecimal(delivery ? "15.00" : "0"),
                new java.math.BigDecimal(delivery ? "194.80" : "179.80"),
                UUID.randomUUID());
        update(
                "INSERT INTO order_items(order_id,product_variant_id,product_name,sku,material,finish,width_cm,height_cm,measurement_reference,quantity,unit_price) VALUES (?,?,'Moldura Maresia','MARESIA','Madeira','Natural',30,40.5,'INTERNAL',2,89.90)",
                order,
                variant);
        update(
                "INSERT INTO payment_attempts(order_id,payment_method,status,amount,idempotency_key,request_hash) VALUES (?,'PIX','APPROVED',179.80,?,repeat('b',64))",
                order,
                UUID.randomUUID());
        return order;
    }

    static long quote(String notes) throws SQLException {
        return number(
                "INSERT INTO quotes(user_id,product_type,width_cm,height_cm,measurement_reference,desired_finish,requires_printing,notes) VALUES (?,'FRAME',50,70,'EXTERNAL','Preto fosco',true,?) RETURNING id",
                customer,
                notes);
    }

    static long count(String sql, Object... args) throws SQLException {
        return number(sql, args);
    }

    @Test
    void paidOrderSendsOneEmailWithItemsAndLink() throws Exception {
        long order = paidOrder("DELIVERY");
        assertEquals(1, notifications.processDue());
        assertEquals(0, notifications.processDue());
        assertEquals(1, sent.size());
        EmailMessage message = sent.getFirst();
        assertEquals("loja@exemplo.test", message.to());
        assertEquals("Pedido #" + order + " pago — R$ 194,80", message.subject());
        assertTrue(message.body().contains("Entrega para Ana Teste: Rua das Flores, 10"), message.body());
        assertTrue(message.body().contains("- 2 x Moldura Maresia, Natural, 30 x 40,5 cm: R$ 179,80"), message.body());
        assertTrue(message.body().contains("https://loja.exemplo.test/#admin/order/" + order), message.body());
    }

    @Test
    void quoteAndSupportRequestAreAnnounced() throws Exception {
        long quote = quote("Foto de família.");
        long order = paidOrder("PICKUP");
        long request = number(
                "INSERT INTO support_requests(user_id,order_id,request_type,description) VALUES (?,?,'CANCELLATION','Comprei errado.') RETURNING id",
                customer,
                order);
        assertEquals(3, notifications.processDue());
        var subjects = sent.stream().map(EmailMessage::subject).toList();
        assertTrue(subjects.contains("Novo pedido de orçamento #" + quote), subjects.toString());
        assertTrue(
                subjects.contains("Nova solicitação de atendimento #" + request + ": Cancelamento"),
                subjects.toString());
        String quoteBody = sent.stream()
                .filter(m -> m.subject().startsWith("Novo pedido de orçamento"))
                .findFirst()
                .orElseThrow()
                .body();
        assertTrue(quoteBody.contains("Peça: Moldura"), quoteBody);
        assertTrue(quoteBody.contains("Medida: 50 x 70 cm (medida externa)"), quoteBody);
        assertTrue(quoteBody.contains("Com impressão"), quoteBody);
        assertTrue(quoteBody.contains("Foto de família."), quoteBody);
    }

    @Test
    void failedEmailIsRetriedLaterAndNotMarkedSent() throws Exception {
        long quote = quote("");
        failing = true;
        assertEquals(1, notifications.processDue());
        assertEquals(
                1,
                count(
                        "SELECT attempts FROM store_notifications WHERE kind='QUOTE' AND reference_id=? AND sent_at IS NULL",
                        quote));
        failing = false;
        assertEquals(0, notifications.processDue());
        update("UPDATE store_notifications SET next_attempt_at = statement_timestamp() WHERE reference_id=?", quote);
        assertEquals(1, notifications.processDue());
        assertEquals(1, sent.size());
        assertEquals(
                1,
                count(
                        "SELECT count(*) FROM store_notifications WHERE kind='QUOTE' AND reference_id=? AND sent_at IS NOT NULL",
                        quote));
    }

    @Test
    void oldEventsAreNotAnnounced() throws Exception {
        long quote = quote("");
        update("UPDATE quotes SET created_at = statement_timestamp() - interval '3 days' WHERE id=?", quote);
        assertEquals(0, notifications.processDue());
        assertTrue(sent.isEmpty());
    }
}
