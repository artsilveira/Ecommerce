package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.service.SupportHashes;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class AdminOrderRepository {
    public record Transition(AdminOrderDetail detail, boolean replayed) {}

    private final OrderRepository orders;

    public AdminOrderRepository(OrderRepository orders) {
        this.orders = orders;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public AdminOrderPage list(AdminOrderFilter filter) throws SQLException {
        orders.expirePending();
        String sql = """
            SELECT o.id, o.status, o.fulfillment_method, o.recipient_name, u.name AS customer_name,
                   u.email AS customer_email, o.total, o.created_at
            FROM public.orders o JOIN public.users u ON u.id = o.user_id
            WHERE 1=1
            """ + (filter.status() == null ? "" : " AND o.status = ?")
                + (filter.fulfillmentMethod() == null ? "" : " AND o.fulfillment_method = ?")
                + " ORDER BY o.id DESC LIMIT 21 OFFSET ?";
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            if (filter.status() != null) statement.setString(parameter++, filter.status());
            if (filter.fulfillmentMethod() != null) statement.setString(parameter++, filter.fulfillmentMethod());
            statement.setLong(parameter, (long) (filter.page() - 1) * 20);
            List<AdminOrderPage.Summary> rows = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    rows.add(new AdminOrderPage.Summary(
                            result.getLong("id"),
                            result.getString("status"),
                            result.getString("fulfillment_method"),
                            result.getString("recipient_name"),
                            result.getString("customer_name"),
                            result.getString("customer_email"),
                            result.getBigDecimal("total"),
                            result.getObject("created_at", OffsetDateTime.class)
                                    .toInstant()
                                    .toString()));
            }
            boolean hasNext = rows.size() > 20;
            if (hasNext) rows.removeLast();
            return new AdminOrderPage(rows, filter.page(), 20, hasNext);
        }
    }

    public AdminOrderDetail find(long id) throws SQLException {
        orders.expirePending();
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                AdminOrderDetail snapshot = detail(connection, id);
                connection.commit();
                return snapshot;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Transition transition(long actorId, long orderId, UUID key, OrderTransitionRequest request)
            throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, key);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT order_id, performed_by, previous_status, new_status, reason FROM public.order_history WHERE operation_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("order_id") != orderId
                                    || !Objects.equals(result.getObject("performed_by", Long.class), actorId)
                                    || !Objects.equals(result.getString("previous_status"), request.expectedStatus())
                                    || !Objects.equals(result.getString("new_status"), request.newStatus())
                                    || !Objects.equals(result.getString("reason"), request.reason())) throw conflict();
                            lockRead(connection, orderId);
                            AdminOrderDetail current = detail(connection, orderId);
                            connection.commit();
                            return new Transition(current, true);
                        }
                    }
                }
                String current, method;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT status, fulfillment_method FROM public.orders WHERE id = ? FOR UPDATE")) {
                    statement.setLong(1, orderId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        current = result.getString("status");
                        method = result.getString("fulfillment_method");
                    }
                }
                if (!current.equals(request.expectedStatus()))
                    throw new CheckoutException(
                            409,
                            "ORDER_STATUS_CHANGED",
                            "O pedido foi atualizado por outra operação. Confira a situação atual antes de continuar.");
                if (!OrderTransitions.allowed(current, method).contains(request.newStatus()))
                    throw new CheckoutException(
                            409,
                            "INVALID_ORDER_TRANSITION",
                            "Esta etapa não é permitida para a situação e o recebimento do pedido.");
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM public.payment_attempts p JOIN public.orders o ON o.id = p.order_id WHERE p.order_id = ? AND p.status = 'APPROVED' AND p.amount = o.total")) {
                    statement.setLong(1, orderId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new CheckoutException(
                                    409,
                                    "ORDER_PAYMENT_REQUIRED",
                                    "O pedido precisa ter pagamento aprovado para avançar.");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE public.orders SET status = ? WHERE id = ? AND status = ?")) {
                    statement.setString(1, request.newStatus());
                    statement.setLong(2, orderId);
                    statement.setString(3, current);
                    if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.order_history (order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, ?, ?, ?)")) {
                    statement.setLong(1, orderId);
                    statement.setLong(2, actorId);
                    statement.setString(3, current);
                    statement.setString(4, request.newStatus());
                    statement.setString(5, request.reason());
                    statement.setObject(6, key);
                    statement.executeUpdate();
                }
                AdminOrderDetail updated = detail(connection, orderId);
                connection.commit();
                return new Transition(updated, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Transition cancel(long actorId, long orderId, UUID key, OrderCancellationRequest request)
            throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, key);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT order_id, performed_by, previous_status, new_status, reason FROM public.order_history WHERE operation_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("order_id") != orderId
                                    || !Objects.equals(result.getObject("performed_by", Long.class), actorId)
                                    || !Objects.equals(result.getString("previous_status"), request.expectedStatus())
                                    || !"CANCELLED".equals(result.getString("new_status"))
                                    || !Objects.equals(result.getString("reason"), request.reason()))
                                throw new CheckoutException(
                                        409,
                                        "CANCELLATION_IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra operação de pedido.");
                            lockRead(connection, orderId);
                            AdminOrderDetail current = detail(connection, orderId);
                            connection.commit();
                            return new Transition(current, true);
                        }
                    }
                }
                String current;
                try (PreparedStatement statement =
                        connection.prepareStatement("SELECT status FROM public.orders WHERE id = ? FOR UPDATE")) {
                    statement.setLong(1, orderId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        current = result.getString("status");
                    }
                }
                if (!current.equals(request.expectedStatus()))
                    throw new CheckoutException(
                            409,
                            "ORDER_STATUS_CHANGED",
                            "O pedido foi atualizado por outra operação. Confira a situação atual antes de continuar.");
                if (!current.equals("CONFIRMED"))
                    throw new CheckoutException(
                            409,
                            "ORDER_NOT_CANCELLABLE",
                            "Somente pedidos pagos que ainda não entraram em preparação podem ser cancelados diretamente. Nos demais casos, use uma solicitação de atendimento.");
                Refunds.refundOrder(
                        connection,
                        actorId,
                        orderId,
                        current,
                        null,
                        key,
                        request.reason(),
                        SupportHashes.cancellation(actorId, orderId, request),
                        true);
                AdminOrderDetail updated = detail(connection, orderId);
                connection.commit();
                return new Transition(updated, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Transition findByKey(long actorId, long orderId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, key);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM public.order_history WHERE order_id = ? AND performed_by = ? AND operation_key = ?")) {
                    statement.setLong(1, orderId);
                    statement.setLong(2, actorId);
                    statement.setObject(3, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new CheckoutException(404, "TRANSITION_NOT_FOUND", "Atualização não encontrada.");
                    }
                }
                lockRead(connection, orderId);
                AdminOrderDetail current = detail(connection, orderId);
                connection.commit();
                return new Transition(current, true);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static AdminOrderDetail detail(Connection connection, long orderId) throws SQLException {
        AdminOrderDetail.Customer customer;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT u.id, u.name, u.email FROM public.orders o JOIN public.users u ON u.id = o.user_id WHERE o.id = ?")) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                customer = new AdminOrderDetail.Customer(
                        result.getLong("id"), result.getString("name"), result.getString("email"));
            }
        }
        OrderDetail order = OrderRepository.detail(connection, customer.id(), orderId);
        List<AdminOrderDetail.History> history = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT h.id, h.performed_by, u.name AS actor_name, h.previous_status, h.new_status, h.reason, h.created_at FROM public.order_history h LEFT JOIN public.users u ON u.id = h.performed_by WHERE h.order_id = ? ORDER BY h.id")) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    history.add(new AdminOrderDetail.History(
                            result.getLong("id"),
                            result.getObject("performed_by", Long.class),
                            result.getString("actor_name"),
                            result.getString("previous_status"),
                            result.getString("new_status"),
                            result.getString("reason"),
                            result.getObject("created_at", OffsetDateTime.class)
                                    .toInstant()
                                    .toString()));
            }
        }
        return new AdminOrderDetail(
                order,
                customer,
                history,
                OrderTransitions.allowed(order.status(), order.fulfillmentMethod()),
                Refunds.forOrder(connection, orderId));
    }

    private static void lockRead(Connection connection, long orderId) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT id FROM public.orders WHERE id = ? FOR SHARE")) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
            }
        }
    }

    private static void lockKey(Connection connection, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "admin-order-transition:" + key);
            statement.executeQuery().close();
        }
    }

    private static CheckoutException notFound() {
        return new CheckoutException(404, "ORDER_NOT_FOUND", "Pedido não encontrado.");
    }

    private static CheckoutException conflict() {
        return new CheckoutException(
                409,
                "TRANSITION_IDEMPOTENCY_CONFLICT",
                "Esta confirmação já está associada a outra atualização de pedido.");
    }
}
