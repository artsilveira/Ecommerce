package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.PaymentAlert;
import java.math.BigDecimal;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.logging.Logger;

public class PaymentAlertRepository {
    private static final Logger LOGGER = Logger.getLogger(PaymentAlertRepository.class.getName());

    public record Target(Long orderId, Long customOrderId) {
        public static Target order(long id) {
            return new Target(id, null);
        }

        public static Target customOrder(long id) {
            return new Target(null, id);
        }
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    static void raise(
            Connection connection,
            String kind,
            String paymentId,
            Target target,
            Long refundId,
            BigDecimal amount,
            String detail)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            INSERT INTO public.payment_alerts (kind, provider_payment_id, order_id, custom_order_id, refund_id, amount, detail)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT ON CONSTRAINT payment_alerts_unique DO NOTHING
            """)) {
            statement.setString(1, kind);
            statement.setString(2, paymentId);
            statement.setObject(3, target.orderId(), Types.BIGINT);
            statement.setObject(4, target.customOrderId(), Types.BIGINT);
            statement.setObject(5, refundId, Types.BIGINT);
            statement.setBigDecimal(6, amount);
            statement.setString(7, detail);
            if (statement.executeUpdate() == 1) LOGGER.severe(detail);
        }
    }

    public void reversed(Target target, String paymentId, String status, BigDecimal amount) throws SQLException {
        String payments = target.orderId() != null ? "payment_attempts" : "custom_order_payments";
        String owner = target.orderId() != null ? "order_id" : "custom_order_id";
        String refund = target.orderId() != null ? "payment_attempt_id" : "custom_order_payment_id";
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                boolean unexplained;
                try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM public." + payments
                        + " p WHERE p." + owner + " = ? AND p.provider = 'MERCADO_PAGO' AND p.provider_payment_id = ?"
                        + " AND p.status = 'APPROVED' AND NOT EXISTS (SELECT 1 FROM public.refunds r WHERE r." + refund
                        + " = p.id AND r.status IN ('PENDING', 'APPROVED'))")) {
                    statement.setLong(1, target.orderId() != null ? target.orderId() : target.customOrderId());
                    statement.setString(2, paymentId);
                    try (ResultSet result = statement.executeQuery()) {
                        unexplained = result.next();
                    }
                }
                if (unexplained)
                    raise(
                            connection,
                            "PAYMENT_REVERSED",
                            paymentId,
                            target,
                            null,
                            amount,
                            "Pagamento " + paymentId + " do Mercado Pago ficou "
                                    + (status.equals("charged_back") ? "contestado (chargeback)" : "estornado")
                                    + " fora da loja, mas " + describe(target)
                                    + " continua como pago. Confira antes de entregar.");
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public void unsupported(Target target, String paymentId, BigDecimal amount, String detail) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                boolean exists;
                try (PreparedStatement statement = connection.prepareStatement(
                        target.orderId() != null
                                ? "SELECT 1 FROM public.orders WHERE id = ?"
                                : "SELECT 1 FROM public.custom_orders WHERE id = ?")) {
                    statement.setLong(1, target.orderId() != null ? target.orderId() : target.customOrderId());
                    try (ResultSet result = statement.executeQuery()) {
                        exists = result.next();
                    }
                }
                if (exists) raise(connection, "UNSUPPORTED_PAYMENT", paymentId, target, null, amount, detail);
                else
                    LOGGER.warning("Pagamento " + paymentId + " do Mercado Pago aponta para " + describe(target)
                            + ", que não existe.");
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    static String describe(Target target) {
        return target.orderId() != null ? "o pedido #" + target.orderId() : "a encomenda #" + target.customOrderId();
    }

    public List<PaymentAlert> list(boolean resolved) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement("""
                    SELECT a.*, u.name AS resolver_name FROM public.payment_alerts a
                    LEFT JOIN public.users u ON u.id = a.resolved_by
                    WHERE (a.resolved_at IS NOT NULL) = ?
                    ORDER BY a.created_at DESC, a.id DESC
                    LIMIT 100
                    """)) {
            statement.setBoolean(1, resolved);
            List<PaymentAlert> alerts = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) alerts.add(read(result));
            }
            return List.copyOf(alerts);
        }
    }

    public PaymentAlert resolve(long actorId, long id, String resolution) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT resolved_at FROM public.payment_alerts WHERE id = ? FOR UPDATE")) {
                    statement.setLong(1, id);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new ApiException(404, "PAYMENT_ALERT_NOT_FOUND", "Alerta não encontrado.");
                        if (result.getObject(1) != null)
                            throw new ApiException(
                                    409, "PAYMENT_ALERT_RESOLVED", "Este alerta já foi marcado como resolvido.");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE public.payment_alerts SET resolved_at = statement_timestamp(), resolved_by = ?, resolution = ? WHERE id = ? AND resolved_at IS NULL")) {
                    statement.setLong(1, actorId);
                    statement.setString(2, resolution);
                    statement.setLong(3, id);
                    if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
                }
                PaymentAlert alert;
                try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT a.*, u.name AS resolver_name FROM public.payment_alerts a
                    LEFT JOIN public.users u ON u.id = a.resolved_by WHERE a.id = ?
                    """)) {
                    statement.setLong(1, id);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        alert = read(result);
                    }
                }
                connection.commit();
                return alert;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static PaymentAlert read(ResultSet result) throws SQLException {
        OffsetDateTime resolvedAt = result.getObject("resolved_at", OffsetDateTime.class);
        return new PaymentAlert(
                result.getLong("id"),
                result.getString("kind"),
                result.getString("provider_payment_id"),
                result.getObject("order_id", Long.class),
                result.getObject("custom_order_id", Long.class),
                result.getObject("refund_id", Long.class),
                result.getBigDecimal("amount"),
                result.getString("detail"),
                result.getObject("created_at", OffsetDateTime.class).toInstant().toString(),
                resolvedAt == null ? null : resolvedAt.toInstant().toString(),
                result.getString("resolver_name"),
                result.getString("resolution"));
    }
}
