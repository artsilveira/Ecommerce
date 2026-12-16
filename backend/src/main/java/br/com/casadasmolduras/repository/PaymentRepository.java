package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.model.PaymentAttempt;
import br.com.casadasmolduras.model.PaymentRequest;
import br.com.casadasmolduras.payment.PaymentGateway;
import br.com.casadasmolduras.service.PaymentHashes;
import java.math.BigDecimal;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class PaymentRepository {
    public record Submission(PaymentAttempt payment, OrderDetail order, boolean replayed) {}

    private record LockedOrder(String status, BigDecimal amount) {}

    private final OrderRepository orders;
    private final PaymentGateway gateway;

    public PaymentRepository(OrderRepository orders, PaymentGateway gateway) {
        this.orders = orders;
        this.gateway = gateway;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Submission simulate(long userId, long orderId, UUID key, PaymentRequest request) throws SQLException {
        orders.expirePending();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                LockedOrder order = lockOrder(connection, userId, orderId);
                String requestHash = PaymentHashes.submission(userId, orderId, request);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, request_hash FROM public.payment_attempts WHERE order_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, orderId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (!requestHash.equals(result.getString("request_hash")))
                                throw new ApiException(
                                        409,
                                        "PAYMENT_IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra tentativa de pagamento.");
                            Submission previous = new Submission(
                                    attempt(connection, orderId, result.getLong("id")),
                                    OrderRepository.detail(connection, userId, orderId),
                                    true);
                            connection.commit();
                            return previous;
                        }
                    }
                }
                if (order.status().equals("EXPIRED")) throw expired();
                if (!order.status().equals("PENDING_PAYMENT"))
                    throw new ApiException(409, "ORDER_NOT_PAYABLE", "Este pedido não está disponível para pagamento.");
                if (pastDeadline(connection, orderId)) {
                    orders.release(
                            connection, orderId, null, "EXPIRED", "Prazo de reserva encerrado antes do pagamento.");
                    connection.commit();
                    throw expired();
                }
                PaymentGateway.Decision decision = gateway.simulate(request, order.amount());
                List<long[]> quantities = new ArrayList<>();
                if (decision.status().equals("APPROVED")) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT v.id, i.quantity FROM public.order_items i JOIN public.product_variants v ON v.id = i.product_variant_id WHERE i.order_id = ? ORDER BY v.id FOR UPDATE OF v")) {
                        statement.setLong(1, orderId);
                        try (ResultSet result = statement.executeQuery()) {
                            while (result.next()) quantities.add(new long[] {result.getLong(1), result.getInt(2)});
                        }
                    }
                    if (quantities.isEmpty()) throw new SQLException("Pedido sem itens.", "23514");
                }
                if (pastDeadline(connection, orderId)) {
                    orders.release(
                            connection, orderId, null, "EXPIRED", "Prazo de reserva encerrado antes do pagamento.");
                    connection.commit();
                    throw expired();
                }
                long paymentId;
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.payment_attempts (order_id, payment_method, status, amount, idempotency_key, request_hash, failure_code) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id")) {
                    statement.setLong(1, orderId);
                    statement.setString(2, request.paymentMethod());
                    statement.setString(3, decision.status());
                    statement.setBigDecimal(4, order.amount());
                    statement.setObject(5, key);
                    statement.setString(6, requestHash);
                    statement.setString(7, decision.failureCode());
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        paymentId = result.getLong(1);
                    }
                }
                if (decision.status().equals("APPROVED")) {
                    for (long[] item : quantities) {
                        int quantity = (int) item[1];
                        try (PreparedStatement statement = connection.prepareStatement(
                                "UPDATE public.product_variants SET stock_quantity = stock_quantity - ?, reserved_quantity = reserved_quantity - ? WHERE id = ? AND stock_quantity >= ? AND reserved_quantity >= ?")) {
                            statement.setInt(1, quantity);
                            statement.setInt(2, quantity);
                            statement.setLong(3, item[0]);
                            statement.setInt(4, quantity);
                            statement.setInt(5, quantity);
                            if (statement.executeUpdate() != 1)
                                throw new SQLException("Reserva inconsistente no pagamento.", "23514");
                        }
                        try (PreparedStatement statement = connection.prepareStatement(
                                "INSERT INTO public.stock_movements (product_variant_id, order_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key) VALUES (?, ?, ?, 'SALE', ?, ?, 'Pagamento simulado aprovado.', ?)")) {
                            statement.setLong(1, item[0]);
                            statement.setLong(2, orderId);
                            statement.setLong(3, userId);
                            statement.setInt(4, -quantity);
                            statement.setInt(5, -quantity);
                            statement.setObject(6, UUID.randomUUID());
                            statement.executeUpdate();
                        }
                    }
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE public.orders SET status = 'CONFIRMED' WHERE id = ? AND status = 'PENDING_PAYMENT'")) {
                        statement.setLong(1, orderId);
                        if (statement.executeUpdate() != 1)
                            throw new SQLException("Estado inconsistente no pagamento.", "23514");
                    }
                    OrderRepository.history(
                            connection,
                            orderId,
                            userId,
                            "PENDING_PAYMENT",
                            "CONFIRMED",
                            "Pagamento simulado aprovado.");
                }
                Submission submission = new Submission(
                        attempt(connection, orderId, paymentId),
                        OrderRepository.detail(connection, userId, orderId),
                        false);
                connection.commit();
                return submission;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static boolean pastDeadline(Connection connection, long orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT reservation_expires_at <= clock_timestamp() FROM public.orders WHERE id = ?")) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }

    public List<PaymentAttempt> list(long userId, long orderId) throws SQLException {
        orders.find(userId, orderId);
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT p.id, p.order_id, p.payment_method, p.status, p.amount, p.failure_code, p.created_at FROM public.payment_attempts p JOIN public.orders o ON o.id = p.order_id WHERE o.user_id = ? AND p.order_id = ? ORDER BY p.id DESC")) {
            statement.setLong(1, userId);
            statement.setLong(2, orderId);
            List<PaymentAttempt> attempts = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) attempts.add(read(result));
            }
            return List.copyOf(attempts);
        }
    }

    public Submission findByKey(long userId, long orderId, UUID key) throws SQLException {
        orders.expirePending();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockOrder(connection, userId, orderId);
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM public.payment_attempts WHERE order_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, orderId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new ApiException(404, "PAYMENT_NOT_FOUND", "Tentativa de pagamento não encontrada.");
                        id = result.getLong(1);
                    }
                }
                Submission submission = new Submission(
                        attempt(connection, orderId, id), OrderRepository.detail(connection, userId, orderId), true);
                connection.commit();
                return submission;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static LockedOrder lockOrder(Connection connection, long userId, long orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT status, total FROM public.orders WHERE id = ? AND user_id = ? FOR UPDATE")) {
            statement.setLong(1, orderId);
            statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new ApiException(404, "ORDER_NOT_FOUND", "Pedido não encontrado.");
                return new LockedOrder(result.getString("status"), result.getBigDecimal("total"));
            }
        }
    }

    private static PaymentAttempt attempt(Connection connection, long orderId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id, order_id, payment_method, status, amount, failure_code, created_at FROM public.payment_attempts WHERE order_id = ? AND id = ?")) {
            statement.setLong(1, orderId);
            statement.setLong(2, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new SQLException("Tentativa não encontrada.", "23514");
                return read(result);
            }
        }
    }

    private static PaymentAttempt read(ResultSet result) throws SQLException {
        return new PaymentAttempt(
                result.getLong("id"),
                result.getLong("order_id"),
                result.getString("payment_method"),
                result.getString("status"),
                result.getBigDecimal("amount"),
                result.getString("failure_code"),
                result.getObject("created_at", OffsetDateTime.class).toInstant().toString());
    }

    private static ApiException expired() {
        return new ApiException(
                409, "ORDER_EXPIRED", "A reserva expirou. Escolha as peças novamente para criar outro pedido.");
    }
}
