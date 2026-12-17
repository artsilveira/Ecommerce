package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.CustomOrder;
import br.com.casadasmolduras.model.CustomOrderPayment;
import br.com.casadasmolduras.model.CustomOrderTransitions;
import br.com.casadasmolduras.model.PaymentRequest;
import br.com.casadasmolduras.payment.PaymentGateway;
import br.com.casadasmolduras.service.CustomOrderHashes;
import br.com.casadasmolduras.service.RequestHash;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.logging.Logger;

public class CustomOrderPaymentRepository {
    public record Submission(CustomOrderPayment payment, CustomOrder order, boolean replayed) {}

    public record Payable(String installment, BigDecimal amount) {}

    private record LockedOrder(String status, String method, BigDecimal deposit, BigDecimal balance) {}

    private static final Logger LOGGER = Logger.getLogger(CustomOrderPaymentRepository.class.getName());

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
                                throw new ApiException(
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
                Payable payable = installment(order);
                String installment = payable.installment();
                BigDecimal amount = payable.amount();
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
                    advance(
                            connection,
                            orderId,
                            userId,
                            installment,
                            order.method(),
                            installment.equals("DEPOSIT")
                                    ? "Sinal simulado aprovado por " + method + "; produção iniciada."
                                    : "Saldo simulado aprovado por " + method + "; encomenda liberada.");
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

    public Payable payable(long userId, long orderId) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                Payable payable = installment(lock(connection, userId, orderId));
                connection.commit();
                return payable;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public boolean record(long orderId, String installment, PaymentRepository.ProviderPayment payment)
            throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                long userId;
                LockedOrder order;
                try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT q.user_id, o.status, o.fulfillment_method, o.deposit_amount, o.balance_amount
                    FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id
                    WHERE o.id = ? FOR UPDATE OF o
                    """)) {
                    statement.setLong(1, orderId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            connection.commit();
                            LOGGER.warning("Pagamento " + payment.id() + " do Mercado Pago aponta para a encomenda "
                                    + orderId + ", que não existe.");
                            return false;
                        }
                        userId = result.getLong("user_id");
                        order = new LockedOrder(
                                result.getString("status"),
                                result.getString("fulfillment_method"),
                                result.getBigDecimal("deposit_amount"),
                                result.getBigDecimal("balance_amount"));
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM public.custom_order_payments WHERE provider = 'MERCADO_PAGO' AND provider_payment_id = ? UNION ALL SELECT 1 FROM public.payment_alerts WHERE provider_payment_id = ?")) {
                    statement.setString(1, payment.id());
                    statement.setString(2, payment.id());
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            connection.commit();
                            return false;
                        }
                    }
                }
                BigDecimal expected = installment.equals("DEPOSIT") ? order.deposit() : order.balance();
                boolean approved = payment.status().equals("APPROVED");
                String name = installment.equals("DEPOSIT") ? "sinal" : "saldo";
                if (payment.amount().compareTo(expected) != 0) {
                    if (approved)
                        PaymentAlertRepository.raise(
                                connection,
                                "AMOUNT_MISMATCH",
                                payment.id(),
                                PaymentAlertRepository.Target.customOrder(orderId),
                                null,
                                payment.amount(),
                                "Pagamento " + payment.id() + " do Mercado Pago foi aprovado com valor "
                                        + payment.amount() + ", diferente do " + name + " " + expected
                                        + " da encomenda #" + orderId + ". Estorne pelo painel do Mercado Pago.");
                    connection.commit();
                    return false;
                }
                if (approved) {
                    String awaiting = installment.equals("DEPOSIT") ? "AWAITING_DEPOSIT" : "AWAITING_BALANCE";
                    if (!order.status().equals(awaiting)) {
                        boolean closed = order.status().equals("CANCELLED");
                        PaymentAlertRepository.raise(
                                connection,
                                closed ? "ORDER_CLOSED" : "DUPLICATE_PAYMENT",
                                payment.id(),
                                PaymentAlertRepository.Target.customOrder(orderId),
                                null,
                                payment.amount(),
                                "Pagamento " + payment.id() + " do Mercado Pago (" + name
                                        + ") foi aprovado, mas a encomenda #" + orderId
                                        + (closed ? " está cancelada" : " não estava aguardando o " + name)
                                        + ". Estorne pelo painel do Mercado Pago.");
                        connection.commit();
                        return false;
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.custom_order_payments (custom_order_id, installment_type, payment_method, status, amount, idempotency_key, request_hash, failure_code, provider, provider_payment_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'MERCADO_PAGO', ?)")) {
                    String reference = "mercadopago:" + payment.id();
                    statement.setLong(1, orderId);
                    statement.setString(2, installment);
                    statement.setString(3, payment.paymentMethod());
                    statement.setString(4, payment.status());
                    statement.setBigDecimal(5, expected);
                    statement.setObject(6, UUID.nameUUIDFromBytes(reference.getBytes(StandardCharsets.UTF_8)));
                    statement.setString(7, RequestHash.sha256(reference));
                    statement.setString(8, approved ? null : payment.failureCode());
                    statement.setString(9, payment.id());
                    statement.executeUpdate();
                }
                if (approved)
                    advance(
                            connection,
                            orderId,
                            userId,
                            installment,
                            order.method(),
                            installment.equals("DEPOSIT")
                                    ? "Sinal aprovado pelo Mercado Pago; produção iniciada."
                                    : "Saldo aprovado pelo Mercado Pago; encomenda liberada.");
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static Payable installment(LockedOrder order) {
        if (order.status().equals("AWAITING_DEPOSIT")) return new Payable("DEPOSIT", order.deposit());
        if (order.status().equals("AWAITING_BALANCE") && order.balance().signum() > 0)
            return new Payable("BALANCE", order.balance());
        throw new ApiException(
                409, "CUSTOM_ORDER_NOT_PAYABLE", "Esta encomenda não possui parcela disponível para pagamento.");
    }

    private static void advance(
            Connection connection, long orderId, long userId, String installment, String method, String reason)
            throws SQLException {
        if (installment.equals("DEPOSIT")) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE public.custom_orders SET status = 'IN_PRODUCTION', production_started_at = statement_timestamp() WHERE id = ? AND status = 'AWAITING_DEPOSIT'")) {
                statement.setLong(1, orderId);
                if (statement.executeUpdate() != 1)
                    throw new SQLException("Estado inconsistente no pagamento.", "23514");
            }
            CustomOrderRepository.history(connection, orderId, userId, "AWAITING_DEPOSIT", "IN_PRODUCTION", reason);
        } else {
            String ready = CustomOrderTransitions.ready(method);
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE public.custom_orders SET status = ? WHERE id = ? AND status = 'AWAITING_BALANCE'")) {
                statement.setString(1, ready);
                statement.setLong(2, orderId);
                if (statement.executeUpdate() != 1)
                    throw new SQLException("Estado inconsistente no pagamento.", "23514");
            }
            CustomOrderRepository.history(connection, orderId, userId, "AWAITING_BALANCE", ready, reason);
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
                            throw new ApiException(404, "PAYMENT_NOT_FOUND", "Tentativa de pagamento não encontrada.");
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
                if (!result.next()) throw new ApiException(404, "CUSTOM_ORDER_NOT_FOUND", "Encomenda não encontrada.");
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
