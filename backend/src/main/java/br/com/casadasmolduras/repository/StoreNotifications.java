package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.config.StoreNotificationSettings;
import br.com.casadasmolduras.mail.EmailMessage;
import br.com.casadasmolduras.mail.Mailer;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

public class StoreNotifications {
    private static final Logger LOGGER = Logger.getLogger(StoreNotifications.class.getName());
    private static final int BATCH = 20;
    private static final long MAX_DELAY_SECONDS = 6 * 60 * 60;
    private static final Map<String, String> PIECES =
            Map.of("FRAME", "Moldura", "ARTWORK", "Quadro", "MIRROR", "Espelho");
    private static final Map<String, String> SUPPORT = Map.of(
            "CANCELLATION", "Cancelamento",
            "DAMAGE", "Avaria",
            "EXCHANGE", "Troca",
            "CHANGE", "Alteração da encomenda",
            "OTHER", "Outro assunto");
    private static final String[] DISCOVERY = {"""
        INSERT INTO public.store_notifications (kind, reference_id)
        SELECT DISTINCT 'ORDER_PAID', order_id FROM public.payment_attempts
        WHERE status = 'APPROVED' AND created_at > statement_timestamp() - interval '2 days'
        ON CONFLICT DO NOTHING
        """, """
        INSERT INTO public.store_notifications (kind, reference_id)
        SELECT 'CUSTOM_ORDER_PAYMENT', id FROM public.custom_order_payments
        WHERE status = 'APPROVED' AND created_at > statement_timestamp() - interval '2 days'
        ON CONFLICT DO NOTHING
        """, """
        INSERT INTO public.store_notifications (kind, reference_id)
        SELECT 'QUOTE', id FROM public.quotes WHERE created_at > statement_timestamp() - interval '2 days'
        ON CONFLICT DO NOTHING
        """, """
        INSERT INTO public.store_notifications (kind, reference_id)
        SELECT 'SUPPORT_REQUEST', id FROM public.support_requests
        WHERE created_at > statement_timestamp() - interval '2 days'
        ON CONFLICT DO NOTHING
        """};

    private record Due(long id, String kind, long reference, int attempts) {}

    public record Item(
            String name, String finish, BigDecimal width, BigDecimal height, int quantity, BigDecimal total) {}

    public record PaidOrder(
            long id,
            String customer,
            String email,
            String fulfillment,
            String recipient,
            String address,
            BigDecimal total,
            List<Item> items) {}

    public record CustomOrderPayment(
            long customOrderId,
            String installment,
            BigDecimal amount,
            BigDecimal total,
            String customer,
            String email) {}

    public record Quote(
            long id,
            String customer,
            String email,
            String piece,
            BigDecimal width,
            BigDecimal height,
            String reference,
            String finish,
            boolean printing,
            String notes) {}

    public record SupportRequest(
            long id,
            String customer,
            String email,
            String type,
            Long orderId,
            Long customOrderId,
            String description) {}

    private final Mailer mailer;
    private final StoreNotificationSettings settings;

    public StoreNotifications(Mailer mailer, StoreNotificationSettings settings) {
        this.mailer = mailer;
        this.settings = settings;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public int processDue() throws SQLException {
        discover();
        int processed = 0;
        while (processed < BATCH && processNext()) processed++;
        return processed;
    }

    void discover() throws SQLException {
        try (Connection connection = open()) {
            for (String sql : DISCOVERY)
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.executeUpdate();
                }
        }
    }

    boolean processNext() throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                Due due = next(connection);
                if (due == null) {
                    connection.commit();
                    return false;
                }
                EmailMessage message = message(connection, due);
                if (message == null) {
                    sent(connection, due);
                    connection.commit();
                    return true;
                }
                try {
                    mailer.send(message);
                    sent(connection, due);
                } catch (IOException | RuntimeException exception) {
                    long delay = retry(connection, due);
                    LOGGER.warning("Aviso #" + due.id() + " para a loja não foi enviado. Nova tentativa em "
                            + delay / 60 + " min. Tipo: " + exception.getClass().getSimpleName());
                }
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static Due next(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT id, kind, reference_id, attempts FROM public.store_notifications
            WHERE sent_at IS NULL AND next_attempt_at <= statement_timestamp()
              AND created_at > statement_timestamp() - interval '3 days'
            ORDER BY next_attempt_at, id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """)) {
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                return new Due(
                        result.getLong("id"),
                        result.getString("kind"),
                        result.getLong("reference_id"),
                        result.getInt("attempts"));
            }
        }
    }

    private static void sent(Connection connection, Due due) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE public.store_notifications SET sent_at = statement_timestamp() WHERE id = ?")) {
            statement.setLong(1, due.id());
            statement.executeUpdate();
        }
    }

    private static long retry(Connection connection, Due due) throws SQLException {
        long delay = Math.min(MAX_DELAY_SECONDS, 60L << Math.min(due.attempts(), 20));
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.store_notifications
            SET attempts = attempts + 1, next_attempt_at = statement_timestamp() + make_interval(secs => ?)
            WHERE id = ?
            """)) {
            statement.setLong(1, delay);
            statement.setLong(2, due.id());
            statement.executeUpdate();
        }
        return delay;
    }

    private EmailMessage message(Connection connection, Due due) throws SQLException {
        return switch (due.kind()) {
            case "ORDER_PAID" -> {
                PaidOrder order = paidOrder(connection, due.reference());
                yield order == null ? null : message(order);
            }
            case "CUSTOM_ORDER_PAYMENT" -> {
                CustomOrderPayment payment = customOrderPayment(connection, due.reference());
                yield payment == null ? null : message(payment);
            }
            case "QUOTE" -> {
                Quote quote = quote(connection, due.reference());
                yield quote == null ? null : message(quote);
            }
            case "SUPPORT_REQUEST" -> {
                SupportRequest request = supportRequest(connection, due.reference());
                yield request == null ? null : message(request);
            }
            default -> null;
        };
    }

    EmailMessage message(PaidOrder order) {
        var body = new StringBuilder("O pedido #" + order.id() + " foi pago e já pode ser separado.\n\n");
        body.append("Cliente: ")
                .append(order.customer())
                .append(" (")
                .append(order.email())
                .append(")\n");
        if (order.fulfillment().equals("DELIVERY"))
            body.append("Entrega para ")
                    .append(order.recipient())
                    .append(": ")
                    .append(order.address())
                    .append('\n');
        else body.append("Retirada na loja por ").append(order.recipient()).append('\n');
        body.append("\nItens:\n");
        for (Item item : order.items())
            body.append("- ")
                    .append(item.quantity())
                    .append(" x ")
                    .append(item.name())
                    .append(", ")
                    .append(item.finish())
                    .append(", ")
                    .append(size(item.width(), item.height()))
                    .append(": ")
                    .append(money(item.total()))
                    .append('\n');
        body.append("\nTotal pago: ").append(money(order.total())).append('\n');
        return email("Pedido #" + order.id() + " pago — " + money(order.total()), body, "#admin/order/" + order.id());
    }

    EmailMessage message(CustomOrderPayment payment) {
        boolean deposit = payment.installment().equals("DEPOSIT");
        String part = deposit ? "O sinal" : "O saldo";
        var body = new StringBuilder(part + " da encomenda #" + payment.customOrderId() + " foi pago: "
                + money(payment.amount()) + " de " + money(payment.total()) + ".\n\n");
        body.append(
                deposit
                        ? "A encomenda já pode entrar em produção.\n"
                        : "A encomenda está quitada e já pode ser entregue ou retirada.\n");
        body.append("\nCliente: ")
                .append(payment.customer())
                .append(" (")
                .append(payment.email())
                .append(")\n");
        return email(
                (deposit ? "Sinal" : "Saldo") + " da encomenda #" + payment.customOrderId() + " pago — "
                        + money(payment.amount()),
                body,
                "#admin/custom-order/" + payment.customOrderId());
    }

    EmailMessage message(Quote quote) {
        var body = new StringBuilder("Chegou um pedido de orçamento novo, o #" + quote.id() + ".\n\n");
        body.append("Cliente: ")
                .append(quote.customer())
                .append(" (")
                .append(quote.email())
                .append(")\n");
        body.append("Peça: ")
                .append(PIECES.getOrDefault(quote.piece(), quote.piece()))
                .append('\n');
        body.append("Medida: ")
                .append(size(quote.width(), quote.height()))
                .append(quote.reference().equals("EXTERNAL") ? " (medida externa)" : " (medida interna)")
                .append('\n');
        body.append("Acabamento: ").append(quote.finish()).append('\n');
        if (quote.printing()) body.append("Com impressão\n");
        if (!quote.notes().isBlank())
            body.append("\nObservações do cliente:\n")
                    .append(quote.notes().strip())
                    .append('\n');
        return email("Novo pedido de orçamento #" + quote.id(), body, "#admin/quote/" + quote.id());
    }

    EmailMessage message(SupportRequest request) {
        String type = SUPPORT.getOrDefault(request.type(), request.type());
        String target = request.orderId() != null
                ? "o pedido #" + request.orderId()
                : "a encomenda #" + request.customOrderId();
        var body = new StringBuilder(
                "Chegou uma solicitação de atendimento nova, a #" + request.id() + ", sobre " + target + ".\n\n");
        body.append("Assunto: ").append(type).append('\n');
        body.append("Cliente: ")
                .append(request.customer())
                .append(" (")
                .append(request.email())
                .append(")\n");
        body.append("\nO que o cliente escreveu:\n")
                .append(request.description().strip())
                .append('\n');
        return email(
                "Nova solicitação de atendimento #" + request.id() + ": " + type,
                body,
                "#admin/support/" + request.id());
    }

    private EmailMessage email(String subject, StringBuilder body, String hash) {
        String link = settings.link(hash);
        if (link != null) body.append("\nAbrir no painel: ").append(link).append('\n');
        body.append("\nEste aviso é enviado automaticamente pelo site da Casa das Molduras.\n");
        return new EmailMessage(settings.recipient(), subject, body.toString());
    }

    static String money(BigDecimal value) {
        NumberFormat format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"));
        return format.format(value).replace('\u00a0', ' ');
    }

    private static String size(BigDecimal width, BigDecimal height) {
        return number(width) + " x " + number(height) + " cm";
    }

    private static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static PaidOrder paidOrder(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT o.id, o.fulfillment_method, o.recipient_name, o.delivery_address, o.total, u.name, u.email
            FROM public.orders o JOIN public.users u ON u.id = o.user_id
            WHERE o.id = ?
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                return new PaidOrder(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getString("email"),
                        result.getString("fulfillment_method"),
                        result.getString("recipient_name"),
                        result.getString("delivery_address"),
                        result.getBigDecimal("total"),
                        items(connection, id));
            }
        }
    }

    private static List<Item> items(Connection connection, long order) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT product_name, finish, width_cm, height_cm, quantity, line_total
            FROM public.order_items WHERE order_id = ? ORDER BY id
            """)) {
            statement.setLong(1, order);
            List<Item> items = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    items.add(new Item(
                            result.getString("product_name"),
                            result.getString("finish"),
                            result.getBigDecimal("width_cm"),
                            result.getBigDecimal("height_cm"),
                            result.getInt("quantity"),
                            result.getBigDecimal("line_total")));
            }
            return items;
        }
    }

    private static CustomOrderPayment customOrderPayment(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT p.custom_order_id, p.installment_type, p.amount, c.total, u.name, u.email
            FROM public.custom_order_payments p
            JOIN public.custom_orders c ON c.id = p.custom_order_id
            JOIN public.quotes q ON q.id = c.quote_id
            JOIN public.users u ON u.id = q.user_id
            WHERE p.id = ? AND p.status = 'APPROVED'
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                return new CustomOrderPayment(
                        result.getLong("custom_order_id"),
                        result.getString("installment_type"),
                        result.getBigDecimal("amount"),
                        result.getBigDecimal("total"),
                        result.getString("name"),
                        result.getString("email"));
            }
        }
    }

    private static Quote quote(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT q.id, q.product_type, q.width_cm, q.height_cm, q.measurement_reference, q.desired_finish,
                   q.requires_printing, q.notes, u.name, u.email
            FROM public.quotes q JOIN public.users u ON u.id = q.user_id
            WHERE q.id = ?
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                return new Quote(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getString("email"),
                        result.getString("product_type"),
                        result.getBigDecimal("width_cm"),
                        result.getBigDecimal("height_cm"),
                        result.getString("measurement_reference"),
                        result.getString("desired_finish"),
                        result.getBoolean("requires_printing"),
                        result.getString("notes"));
            }
        }
    }

    private static SupportRequest supportRequest(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT s.id, s.request_type, s.order_id, s.custom_order_id, s.description, u.name, u.email
            FROM public.support_requests s JOIN public.users u ON u.id = s.user_id
            WHERE s.id = ?
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                return new SupportRequest(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getString("email"),
                        result.getString("request_type"),
                        result.getObject("order_id", Long.class),
                        result.getObject("custom_order_id", Long.class),
                        result.getString("description"));
            }
        }
    }
}
