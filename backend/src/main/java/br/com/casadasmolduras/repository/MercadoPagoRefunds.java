package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.payment.MercadoPagoApi;
import br.com.casadasmolduras.payment.MercadoPagoException;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Logger;

public class MercadoPagoRefunds {
    private static final Logger LOGGER = Logger.getLogger(MercadoPagoRefunds.class.getName());
    private static final int BATCH = 20;
    private static final long MAX_DELAY_SECONDS = 6 * 60 * 60;

    private record Due(
            long id,
            BigDecimal amount,
            UUID key,
            String refundId,
            int attempts,
            String paymentId,
            Long orderId,
            Long customOrderId) {}

    record Outcome(String status, String refundId, String failure, String error) {
        static Outcome approved(String refundId) {
            return new Outcome("APPROVED", refundId, null, null);
        }

        static Outcome declined(String refundId, String failure) {
            return new Outcome("DECLINED", refundId, failure, failure);
        }

        static Outcome pending(String refundId, String error) {
            return new Outcome("PENDING", refundId, null, error);
        }
    }

    private final MercadoPagoApi api;

    public MercadoPagoRefunds(MercadoPagoApi api) {
        this.api = api;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public int processDue() throws SQLException {
        int processed = 0;
        while (processed < BATCH && processNext()) processed++;
        return processed;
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
                Outcome outcome = attempt(due);
                save(connection, due, outcome);
                if (outcome.status().equals("DECLINED") && due.paymentId() != null)
                    PaymentAlertRepository.raise(
                            connection,
                            "REFUND_DECLINED",
                            due.paymentId(),
                            due.orderId() != null
                                    ? PaymentAlertRepository.Target.order(due.orderId())
                                    : PaymentAlertRepository.Target.customOrder(due.customOrderId()),
                            due.id(),
                            due.amount(),
                            "Reembolso #" + due.id() + " de " + due.amount() + " não foi estornado: "
                                    + outcome.failure() + ". Faça o estorno do pagamento " + due.paymentId()
                                    + " pelo painel do Mercado Pago.");
                connection.commit();
                log(due, outcome);
                return true;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static Due next(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT r.id, r.amount, r.idempotency_key, r.provider_refund_id, r.attempts,
                   coalesce(a.provider_payment_id, c.provider_payment_id) AS payment_id,
                   a.order_id, c.custom_order_id
            FROM public.refunds r
            LEFT JOIN public.payment_attempts a ON a.id = r.payment_attempt_id
            LEFT JOIN public.custom_order_payments c ON c.id = r.custom_order_payment_id
            WHERE r.status = 'PENDING' AND r.next_attempt_at <= statement_timestamp()
            ORDER BY r.next_attempt_at, r.id
            LIMIT 1
            FOR UPDATE OF r SKIP LOCKED
            """)) {
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                return new Due(
                        result.getLong("id"),
                        result.getBigDecimal("amount"),
                        result.getObject("idempotency_key", UUID.class),
                        result.getString("provider_refund_id"),
                        result.getInt("attempts"),
                        result.getString("payment_id"),
                        result.getObject("order_id", Long.class),
                        result.getObject("custom_order_id", Long.class));
            }
        }
    }

    private Outcome attempt(Due due) {
        if (due.paymentId() == null) return Outcome.declined(null, "Pagamento sem número no Mercado Pago");
        try {
            MercadoPagoApi.Refund refund = due.refundId() == null
                    ? api.refund(due.paymentId(), due.amount(), due.key().toString())
                    : api.refund(due.paymentId(), due.refundId());
            return switch (refund.status()) {
                case "approved" -> Outcome.approved(refund.id());
                case "rejected", "cancelled" ->
                    Outcome.declined(refund.id(), "Estorno " + refund.status() + " pelo Mercado Pago");
                default -> Outcome.pending(refund.id(), "Estorno " + refund.status() + " no Mercado Pago");
            };
        } catch (MercadoPagoException exception) {
            if (!exception.refused()) return Outcome.pending(due.refundId(), exception.getMessage());
            try {
                if ("refunded".equals(api.payment(due.paymentId()).status())) return Outcome.approved(due.refundId());
            } catch (IOException other) {
                return Outcome.pending(due.refundId(), other.getMessage());
            }
            return Outcome.declined(due.refundId(), "Mercado Pago recusou o estorno (" + exception.status() + ")");
        } catch (IOException exception) {
            return Outcome.pending(due.refundId(), exception.getMessage());
        }
    }

    private static void save(Connection connection, Due due, Outcome outcome) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.refunds
            SET status = ?, failure_code = ?, provider_refund_id = coalesce(?, provider_refund_id),
                attempts = attempts + 1, last_error = ?,
                next_attempt_at = CASE WHEN ? = 'PENDING' THEN statement_timestamp() + ? * interval '1 second' END,
                updated_at = statement_timestamp()
            WHERE id = ? AND status = 'PENDING'
            """)) {
            statement.setString(1, outcome.status());
            statement.setString(2, outcome.failure());
            statement.setString(3, outcome.refundId());
            statement.setString(4, limit(outcome.error(), 200));
            statement.setString(5, outcome.status());
            statement.setLong(6, delay(due.attempts()));
            statement.setLong(7, due.id());
            if (statement.executeUpdate() != 1) throw new SQLException("Reembolso fora de processamento.", "23514");
        }
    }

    static long delay(int attempts) {
        return Math.min(60L << Math.min(attempts, 20), MAX_DELAY_SECONDS);
    }

    private static String limit(String text, int length) {
        if (text == null) return null;
        return text.length() > length ? text.substring(0, length) : text;
    }

    private static void log(Due due, Outcome outcome) {
        if (outcome.status().equals("APPROVED"))
            LOGGER.info("Reembolso #" + due.id() + " estornado pelo Mercado Pago.");
        else if (outcome.status().equals("PENDING"))
            LOGGER.warning("Reembolso #" + due.id() + " continua pendente: " + outcome.error() + ". Nova tentativa em "
                    + delay(due.attempts()) / 60 + " min.");
    }
}
