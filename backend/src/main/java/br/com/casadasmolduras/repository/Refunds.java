package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.Refund;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

final class Refunds {
    private Refunds() {}

    static UUID derived(UUID key, String suffix) {
        return UUID.nameUUIDFromBytes((key + ":" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    static List<Refund> forOrder(Connection connection, long orderId) throws SQLException {
        return list(
                connection,
                "SELECT r.* FROM public.refunds r JOIN public.payment_attempts p ON p.id = r.payment_attempt_id WHERE p.order_id = ? ORDER BY r.id",
                orderId);
    }

    static List<Refund> forCustomOrder(Connection connection, long customOrderId) throws SQLException {
        return list(
                connection,
                "SELECT r.* FROM public.refunds r JOIN public.custom_order_payments p ON p.id = r.custom_order_payment_id WHERE p.custom_order_id = ? ORDER BY r.id",
                customOrderId);
    }

    private static List<Refund> list(Connection connection, String sql, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            List<Refund> refunds = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) refunds.add(read(result));
            }
            return List.copyOf(refunds);
        }
    }

    private static Refund read(ResultSet result) throws SQLException {
        return new Refund(
                result.getLong("id"),
                result.getObject("payment_attempt_id", Long.class),
                result.getObject("custom_order_payment_id", Long.class),
                result.getObject("support_request_id", Long.class),
                result.getBigDecimal("amount"),
                result.getString("status"),
                result.getString("reason"),
                result.getObject("created_at", OffsetDateTime.class).toInstant().toString(),
                result.getString("provider"),
                result.getString("failure_code"));
    }

    static BigDecimal paidOrder(Connection connection, long orderId) throws SQLException {
        return sum(
                connection,
                "SELECT coalesce(sum(amount), 0) FROM public.payment_attempts WHERE order_id = ? AND status = 'APPROVED'",
                orderId);
    }

    static BigDecimal paidCustomOrder(Connection connection, long customOrderId) throws SQLException {
        return sum(
                connection,
                "SELECT coalesce(sum(amount), 0) FROM public.custom_order_payments WHERE custom_order_id = ? AND status = 'APPROVED'",
                customOrderId);
    }

    static BigDecimal refunded(List<Refund> refunds) {
        return refunds.stream()
                .filter(refund -> refund.status().equals("APPROVED"))
                .map(Refund::amount)
                .reduce(new BigDecimal("0.00"), BigDecimal::add);
    }

    private static BigDecimal sum(Connection connection, String sql, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBigDecimal(1).setScale(2);
            }
        }
    }

    static void refundOrder(
            Connection connection,
            long actorId,
            long orderId,
            String currentStatus,
            Long supportRequestId,
            UUID key,
            String reason,
            String hash,
            boolean restock)
            throws SQLException {
        List<Refundable> pending = refundable(connection, """
            SELECT p.id, p.amount, p.provider FROM public.payment_attempts p
            WHERE p.order_id = ? AND p.status = 'APPROVED'
              AND NOT EXISTS (SELECT 1 FROM public.refunds r WHERE r.payment_attempt_id = p.id AND r.status IN ('PENDING', 'APPROVED'))
            ORDER BY p.id
            """, orderId);
        if (pending.isEmpty()) throw nothingToRefund();
        for (Refundable payment : pending)
            insert(
                    connection,
                    payment.id(),
                    null,
                    supportRequestId,
                    payment,
                    actorId,
                    reason,
                    derived(key, "payment:" + payment.id()),
                    hash);
        if (restock) {
            List<long[]> items = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT v.id, i.quantity FROM public.order_items i JOIN public.product_variants v ON v.id = i.product_variant_id WHERE i.order_id = ? ORDER BY v.id FOR UPDATE OF v")) {
                statement.setLong(1, orderId);
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) items.add(new long[] {result.getLong(1), result.getInt(2)});
                }
            }
            for (long[] item : items) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE public.product_variants SET stock_quantity = stock_quantity + ? WHERE id = ?")) {
                    statement.setInt(1, (int) item[1]);
                    statement.setLong(2, item[0]);
                    if (statement.executeUpdate() != 1) throw new SQLException("Variação inexistente.", "23514");
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.stock_movements (product_variant_id, order_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key) VALUES (?, ?, ?, 'RETURN', ?, 0, ?, ?)")) {
                    statement.setLong(1, item[0]);
                    statement.setLong(2, orderId);
                    statement.setLong(3, actorId);
                    statement.setInt(4, (int) item[1]);
                    statement.setString(5, "Reposição após reembolso do pedido #" + orderId + ".");
                    statement.setObject(6, derived(key, "stock:" + item[0]));
                    statement.executeUpdate();
                }
            }
        }
        if (!currentStatus.equals("COMPLETED")) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE public.orders SET status = 'CANCELLED' WHERE id = ? AND status = ?")) {
                statement.setLong(1, orderId);
                statement.setString(2, currentStatus);
                if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO public.order_history (order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, 'CANCELLED', ?, ?)")) {
                statement.setLong(1, orderId);
                statement.setLong(2, actorId);
                statement.setString(3, currentStatus);
                statement.setString(4, reason);
                statement.setObject(5, key);
                statement.executeUpdate();
            }
        }
    }

    static void refundCustomOrder(
            Connection connection,
            long actorId,
            long customOrderId,
            String currentStatus,
            Long supportRequestId,
            UUID key,
            String reason,
            String hash)
            throws SQLException {
        List<Refundable> pending = refundable(connection, """
            SELECT p.id, p.amount, p.provider FROM public.custom_order_payments p
            WHERE p.custom_order_id = ? AND p.status = 'APPROVED'
              AND NOT EXISTS (SELECT 1 FROM public.refunds r WHERE r.custom_order_payment_id = p.id AND r.status IN ('PENDING', 'APPROVED'))
            ORDER BY p.id
            """, customOrderId);
        if (pending.isEmpty()) throw nothingToRefund();
        for (Refundable payment : pending)
            insert(
                    connection,
                    null,
                    payment.id(),
                    supportRequestId,
                    payment,
                    actorId,
                    reason,
                    derived(key, "custom-payment:" + payment.id()),
                    hash);
        if (!currentStatus.equals("COMPLETED")) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE public.custom_orders SET status = 'CANCELLED' WHERE id = ? AND status = ?")) {
                statement.setLong(1, customOrderId);
                statement.setString(2, currentStatus);
                if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO public.custom_order_history (custom_order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, 'CANCELLED', ?, ?)")) {
                statement.setLong(1, customOrderId);
                statement.setLong(2, actorId);
                statement.setString(3, currentStatus);
                statement.setString(4, reason);
                statement.setObject(5, key);
                statement.executeUpdate();
            }
        }
    }

    private record Refundable(long id, BigDecimal amount, String provider) {}

    private static List<Refundable> refundable(Connection connection, String sql, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            List<Refundable> payments = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    payments.add(new Refundable(
                            result.getLong("id"), result.getBigDecimal("amount"), result.getString("provider")));
            }
            return payments;
        }
    }

    private static void insert(
            Connection connection,
            Long paymentAttemptId,
            Long customOrderPaymentId,
            Long supportRequestId,
            Refundable payment,
            long actorId,
            String reason,
            UUID key,
            String hash)
            throws SQLException {
        boolean provider = payment.provider().equals("MERCADO_PAGO");
        try (PreparedStatement statement = connection.prepareStatement("""
            INSERT INTO public.refunds (payment_attempt_id, custom_order_payment_id, support_request_id, amount, status, failure_code, performed_by, reason, idempotency_key, request_hash, provider, next_attempt_at)
            VALUES (?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, CASE WHEN ? THEN statement_timestamp() END)
            """)) {
            statement.setObject(1, paymentAttemptId, Types.BIGINT);
            statement.setObject(2, customOrderPaymentId, Types.BIGINT);
            statement.setObject(3, supportRequestId, Types.BIGINT);
            statement.setBigDecimal(4, payment.amount());
            statement.setString(5, provider ? "PENDING" : "APPROVED");
            statement.setLong(6, actorId);
            statement.setString(7, reason);
            statement.setObject(8, key);
            statement.setString(9, hash);
            statement.setString(10, payment.provider());
            statement.setBoolean(11, provider);
            statement.executeUpdate();
        }
    }

    private static ApiException nothingToRefund() {
        return new ApiException(409, "NOTHING_TO_REFUND", "Não há pagamento aprovado pendente de reembolso.");
    }
}
