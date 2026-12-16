package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.CustomOrder;
import br.com.casadasmolduras.model.CustomOrderPayment;
import br.com.casadasmolduras.model.CustomOrderTransitions;
import br.com.casadasmolduras.model.PaymentRequest;
import br.com.casadasmolduras.payment.PaymentGateway;
import br.com.casadasmolduras.service.CustomOrderHashes;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

public class CustomOrderPaymentRepository {
    public record Submission(CustomOrderPayment payment, CustomOrder order, boolean replayed) {}

    private record LockedOrder(String status, String method, BigDecimal deposit, BigDecimal balance) {}

    private final PaymentGateway gateway;

    public CustomOrderPaymentRepository(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Submission simulate(long userId, long orderId, UUID key, PaymentRequest request) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                LockedOrder order = lock(connection, userId, orderId);
                String requestHash = CustomOrderHashes.payment(userId, orderId, request);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, request_hash FROM public.custom_order_payments WHERE custom_order_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, orderId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (!requestHash.equals(result.getString("request_hash")))
                                throw new CheckoutException(
                                        409,
                                        "PAYMENT_IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra tentativa de pagamento.");
                            Submission previous = new Submission(
                                    attempt(connection, orderId, result.getLong("id")),
                                    CustomOrderRepository.detail(connection, userId, orderId),
                                    true);
                            connection.commit();
                            return previous;
                        }
                    }
                }
                String installment;
                BigDecimal amount;
                if (order.status().equals("AWAITING_DEPOSIT")) {
                    installment = "DEPOSIT";
                    amount = order.deposit();
                } else if (order.status().equals("AWAITING_BALANCE")
                        && order.balance().signum() > 0) {
                    installment = "BALANCE";
                    amount = order.balance();
                } else
                    throw new CheckoutException(
                            409,
                            "CUSTOM_ORDER_NOT_PAYABLE",
                            "Esta encomenda não possui parcela disponível para pagamento.");
                PaymentGateway.Decision decision = gateway.simulate(request, amount);
                long paymentId;
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.custom_order_payments (custom_order_id, installment_type, payment_method, status, amount, idempotency_key, request_hash, failure_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id")) {
                    statement.setLong(1, orderId);
                    statement.setString(2, installment);
                    statement.setString(3, request.paymentMethod());
                    statement.setString(4, decision.status());
                    statement.setBigDecimal(5, amount);
                    statement.setObject(6, key);
                    statement.setString(7, requestHash);
                    statement.setString(8, decision.failureCode());
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        paymentId = result.getLong(1);
                    }
                }
                if (decision.status().equals("APPROVED")) {
                    String method = request.paymentMethod().equals("PIX") ? "Pix" : "cartão";
                    if (installment.equals("DEPOSIT")) {
                        try (PreparedStatement statement = connection.prepareStatement(
                                "UPDATE public.custom_orders SET status = 'IN_PRODUCTION', production_started_at = statement_timestamp() WHERE id = ? AND status = 'AWAITING_DEPOSIT'")) {
                            statement.setLong(1, orderId);
                            if (statement.executeUpdate() != 1)
                                throw new SQLException("Estado inconsistente no pagamento.", "23514");
                        }
                        CustomOrderRepository.history(
                                connection,
                                orderId,
                                userId,
                                "AWAITING_DEPOSIT",
                                "IN_PRODUCTION",
                                "Sinal simulado aprovado por " + method + "; produção iniciada.");
                    } else {
                        String ready = CustomOrderTransitions.ready(order.method());
                        try (PreparedStatement statement = connection.prepareStatement(
                                "UPDATE public.custom_orders SET status = ? WHERE id = ? AND status = 'AWAITING_BALANCE'")) {
                            statement.setString(1, ready);
                            statement.setLong(2, orderId);
                            if (statement.executeUpdate() != 1)
                                throw new SQLException("Estado inconsistente no pagamento.", "23514");
                        }
                        CustomOrderRepository.history(
                                connection,
                                orderId,
                                userId,
                                "AWAITING_BALANCE",
                                ready,
                                "Saldo simulado aprovado por " + method + "; encomenda liberada.");
                    }
                }
                Submission submission = new Submission(
                        attempt(connection, orderId, paymentId),
                        CustomOrderRepository.detail(connection, userId, orderId),
                        false);
                connection.commit();
                return submission;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public List<CustomOrderPayment> list(long userId, long orderId) throws SQLException {
        try (Connection connection = open()) {
            CustomOrderRepository.detail(connection, userId, orderId);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM public.custom_order_payments WHERE custom_order_id = ? ORDER BY id DESC")) {
                statement.setLong(1, orderId);
                List<CustomOrderPayment> payments = new ArrayList<>();
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) payments.add(CustomOrderRepository.payment(result));
                }
                return List.copyOf(payments);
            }
        }
    }

    public Submission findByKey(long userId, long orderId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lock(connection, userId, orderId);
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM public.custom_order_payments WHERE custom_order_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, orderId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new CheckoutException(
                                    404, "PAYMENT_NOT_FOUND", "Tentativa de pagamento não encontrada.");
                        id = result.getLong(1);
                    }
                }
                Submission submission = new Submission(
                        attempt(connection, orderId, id),
                        CustomOrderRepository.detail(connection, userId, orderId),
                        true);
                connection.commit();
                return submission;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static LockedOrder lock(Connection connection, long userId, long orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT o.status, o.fulfillment_method, o.deposit_amount, o.balance_amount
            FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id
            WHERE o.id = ? AND q.user_id = ? FOR UPDATE OF o
            """)) {
            statement.setLong(1, orderId);
            statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next())
                    throw new CheckoutException(404, "CUSTOM_ORDER_NOT_FOUND", "Encomenda não encontrada.");
                return new LockedOrder(
                        result.getString("status"),
                        result.getString("fulfillment_method"),
                        result.getBigDecimal("deposit_amount"),
                        result.getBigDecimal("balance_amount"));
            }
        }
    }

    private static CustomOrderPayment attempt(Connection connection, long orderId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM public.custom_order_payments WHERE custom_order_id = ? AND id = ?")) {
            statement.setLong(1, orderId);
            statement.setLong(2, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new SQLException("Tentativa não encontrada.", "23514");
                return CustomOrderRepository.payment(result);
            }
        }
    }
}
