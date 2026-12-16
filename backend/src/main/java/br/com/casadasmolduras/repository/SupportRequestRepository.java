package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.service.SupportHashes;
import java.math.BigDecimal;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class SupportRequestRepository {
    public static final Set<String> STATUSES = Set.of("OPEN", "UNDER_REVIEW", "RESOLVED", "REJECTED");

    public record Result(SupportRequest request, boolean replayed) {}

    private static final String SELECT = """
        SELECT s.*, u.name AS customer_name, u.email AS customer_email, r.name AS resolver_name
        FROM public.support_requests s JOIN public.users u ON u.id = s.user_id LEFT JOIN public.users r ON r.id = s.resolved_by
        """;

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Result create(long userId, UUID key, SupportRequestSubmission submission) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lock(connection, "support-request:" + userId + ":" + key);
                String hash = SupportHashes.submission(userId, submission);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, request_hash FROM public.support_requests WHERE user_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, userId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (!hash.equals(result.getString("request_hash")))
                                throw new ApiException(
                                        409,
                                        "IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra solicitação.");
                            SupportRequest existing = detail(connection, userId, result.getLong("id"));
                            connection.commit();
                            return new Result(existing, true);
                        }
                    }
                }
                String refusal;
                if (submission.orderId() != null) {
                    String status;
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT status FROM public.orders WHERE id = ? AND user_id = ? FOR UPDATE")) {
                        statement.setLong(1, submission.orderId());
                        statement.setLong(2, userId);
                        try (ResultSet result = statement.executeQuery()) {
                            if (!result.next())
                                throw new ApiException(404, "ORDER_NOT_FOUND", "Pedido não encontrado.");
                            status = result.getString(1);
                        }
                    }
                    refusal = SupportRules.orderRefusal(submission.requestType(), status);
                    if (refusal == null
                            && submission.requestType().equals("EXCHANGE")
                            && !withinExchangeWindow(connection, submission.orderId()))
                        refusal = "O prazo de " + SupportRules.EXCHANGE_DAYS + " dias para troca sem avaria terminou.";
                } else {
                    String status;
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT o.status FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE o.id = ? AND q.user_id = ? FOR UPDATE OF o")) {
                        statement.setLong(1, submission.customOrderId());
                        statement.setLong(2, userId);
                        try (ResultSet result = statement.executeQuery()) {
                            if (!result.next())
                                throw new ApiException(404, "CUSTOM_ORDER_NOT_FOUND", "Encomenda não encontrada.");
                            status = result.getString(1);
                        }
                    }
                    refusal = SupportRules.customOrderRefusal(submission.requestType(), status);
                }
                if (refusal != null) throw new ApiException(409, "SUPPORT_REQUEST_NOT_ALLOWED", refusal);
                try (PreparedStatement statement =
                        connection.prepareStatement("SELECT id FROM public.support_requests WHERE "
                                + (submission.orderId() != null ? "order_id" : "custom_order_id")
                                + " = ? AND status IN ('OPEN', 'UNDER_REVIEW')")) {
                    statement.setLong(
                            1, submission.orderId() != null ? submission.orderId() : submission.customOrderId());
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next())
                            throw new ApiException(
                                    409,
                                    "SUPPORT_REQUEST_ALREADY_OPEN",
                                    "Já existe uma solicitação em andamento para este item. Acompanhe a solicitação #"
                                            + result.getLong(1) + ".");
                    }
                }
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.support_requests (user_id, order_id, custom_order_id, request_type, description, idempotency_key, request_hash) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id")) {
                    statement.setLong(1, userId);
                    statement.setObject(2, submission.orderId(), Types.BIGINT);
                    statement.setObject(3, submission.customOrderId(), Types.BIGINT);
                    statement.setString(4, submission.requestType());
                    statement.setString(5, submission.description());
                    statement.setObject(6, key);
                    statement.setString(7, hash);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        id = result.getLong(1);
                    }
                }
                SupportRequest created = detail(connection, userId, id);
                connection.commit();
                return new Result(created, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public SupportRequest findForCustomer(long userId, long id) throws SQLException {
        return find(userId, id);
    }

    public SupportRequest findForAdmin(long id) throws SQLException {
        return find(null, id);
    }

    protected SupportRequest find(Long userId, long id) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                SupportRequest request = detail(connection, userId, id);
                connection.commit();
                return request;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public SupportRequest findByKey(long userId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lock(connection, "support-request:" + userId + ":" + key);
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM public.support_requests WHERE user_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, userId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        id = result.getLong(1);
                    }
                }
                SupportRequest request = detail(connection, userId, id);
                connection.commit();
                return request;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public SupportRequestPage listForCustomer(long userId, int page) throws SQLException {
        return list(userId, null, page);
    }

    public SupportRequestPage listForAdmin(String status, int page) throws SQLException {
        return list(null, status, page);
    }

    protected SupportRequestPage list(Long userId, String status, int page) throws SQLException {
        String sql = "SELECT id FROM public.support_requests WHERE 1=1" + (userId == null ? "" : " AND user_id = ?")
                + (status == null ? "" : " AND status = ?") + " ORDER BY id DESC LIMIT 21 OFFSET ?";
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                List<Long> ids = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    int index = 1;
                    if (userId != null) statement.setLong(index++, userId);
                    if (status != null) statement.setString(index++, status);
                    statement.setLong(index, (long) (page - 1) * 20);
                    try (ResultSet result = statement.executeQuery()) {
                        while (result.next()) ids.add(result.getLong(1));
                    }
                }
                boolean hasNext = ids.size() > 20;
                if (hasNext) ids.removeLast();
                List<SupportRequest> items = new ArrayList<>();
                for (long id : ids) items.add(detail(connection, userId, id));
                connection.commit();
                return new SupportRequestPage(items, page, 20, hasNext);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Result review(long actorId, long id) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                String status = lockRequest(connection, id).status();
                boolean replayed = status.equals("UNDER_REVIEW");
                if (!replayed) {
                    if (!status.equals("OPEN")) throw closed();
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE public.support_requests SET status = 'UNDER_REVIEW' WHERE id = ? AND status = 'OPEN'")) {
                        statement.setLong(1, id);
                        if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
                    }
                }
                SupportRequest request = detail(connection, null, id);
                connection.commit();
                return new Result(request, replayed);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Result decide(long actorId, long id, UUID key, SupportDecision decision) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lock(connection, "support-decision:" + key);
                String hash = SupportHashes.decision(actorId, id, decision);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, decision_hash FROM public.support_requests WHERE decision_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("id") != id || !hash.equals(result.getString("decision_hash")))
                                throw new ApiException(
                                        409,
                                        "DECISION_IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra decisão.");
                            SupportRequest current = detail(connection, null, id);
                            connection.commit();
                            return new Result(current, true);
                        }
                    }
                }
                Locked locked = lockRequest(connection, id);
                if (!locked.status().equals(decision.expectedStatus())) {
                    if (Set.of("RESOLVED", "REJECTED").contains(locked.status())) throw closed();
                    throw new ApiException(
                            409,
                            "SUPPORT_REQUEST_STATUS_CHANGED",
                            "A solicitação foi atualizada por outra operação. Confira a situação atual antes de continuar.");
                }
                if (decision.refund()) {
                    String reason = "Solicitação de atendimento #" + id + ": " + decision.resolution();
                    if (locked.orderId() != null) {
                        if (decision.restock() && locked.type().equals("DAMAGE"))
                            throw new ApiException(
                                    409,
                                    "RESTOCK_NOT_ALLOWED",
                                    "Peças avariadas não voltam automaticamente ao estoque vendável.");
                        String status;
                        try (PreparedStatement statement = connection.prepareStatement(
                                "SELECT status FROM public.orders WHERE id = ? FOR UPDATE")) {
                            statement.setLong(1, locked.orderId());
                            try (ResultSet result = statement.executeQuery()) {
                                result.next();
                                status = result.getString(1);
                            }
                        }
                        Refunds.refundOrder(
                                connection,
                                actorId,
                                locked.orderId(),
                                status,
                                id,
                                key,
                                reason,
                                hash,
                                decision.restock());
                    } else {
                        if (decision.restock())
                            throw new ApiException(
                                    409, "RESTOCK_NOT_ALLOWED", "Encomendas não utilizam o estoque de peças prontas.");
                        String status;
                        try (PreparedStatement statement = connection.prepareStatement(
                                "SELECT status FROM public.custom_orders WHERE id = ? FOR UPDATE")) {
                            statement.setLong(1, locked.customOrderId());
                            try (ResultSet result = statement.executeQuery()) {
                                result.next();
                                status = result.getString(1);
                            }
                        }
                        Refunds.refundCustomOrder(
                                connection, actorId, locked.customOrderId(), status, id, key, reason, hash);
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE public.support_requests SET status = ?, resolution = ?, resolved_by = ?, resolved_at = statement_timestamp(), decision_key = ?, decision_hash = ?
                    WHERE id = ? AND status = ?
                    """)) {
                    statement.setString(1, decision.decision());
                    statement.setString(2, decision.resolution());
                    statement.setLong(3, actorId);
                    statement.setObject(4, key);
                    statement.setString(5, hash);
                    statement.setLong(6, id);
                    statement.setString(7, locked.status());
                    if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
                }
                SupportRequest updated = detail(connection, null, id);
                connection.commit();
                return new Result(updated, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Result findDecision(long actorId, long id, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lock(connection, "support-decision:" + key);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM public.support_requests WHERE id = ? AND resolved_by = ? AND decision_key = ?")) {
                    statement.setLong(1, id);
                    statement.setLong(2, actorId);
                    statement.setObject(3, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new ApiException(404, "DECISION_NOT_FOUND", "Decisão não encontrada.");
                    }
                }
                SupportRequest request = detail(connection, null, id);
                connection.commit();
                return new Result(request, true);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private record Locked(String status, String type, Long orderId, Long customOrderId) {}

    private static Locked lockRequest(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT status, request_type, order_id, custom_order_id FROM public.support_requests WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                return new Locked(
                        result.getString("status"),
                        result.getString("request_type"),
                        result.getObject("order_id", Long.class),
                        result.getObject("custom_order_id", Long.class));
            }
        }
    }

    private static boolean withinExchangeWindow(Connection connection, long orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT max(created_at) + make_interval(days => ?) >= statement_timestamp() FROM public.order_history WHERE order_id = ? AND new_status = 'COMPLETED'")) {
            statement.setInt(1, SupportRules.EXCHANGE_DAYS);
            statement.setLong(2, orderId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }

    static SupportRequest detail(Connection connection, Long userId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                SELECT + " WHERE s.id = ?" + (userId == null ? "" : " AND s.user_id = ?"))) {
            statement.setLong(1, id);
            if (userId != null) statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                Long orderId = result.getObject("order_id", Long.class),
                        customOrderId = result.getObject("custom_order_id", Long.class);
                List<Refund> refunds;
                SupportRequest.Target target;
                if (orderId != null) {
                    refunds = Refunds.forOrder(connection, orderId);
                    target = target(
                            connection,
                            "SELECT status, fulfillment_method, total FROM public.orders WHERE id = ?",
                            orderId,
                            Refunds.paidOrder(connection, orderId),
                            refunds);
                } else {
                    refunds = Refunds.forCustomOrder(connection, customOrderId);
                    target = target(
                            connection,
                            "SELECT status, fulfillment_method, total FROM public.custom_orders WHERE id = ?",
                            customOrderId,
                            Refunds.paidCustomOrder(connection, customOrderId),
                            refunds);
                }
                OffsetDateTime resolvedAt = result.getObject("resolved_at", OffsetDateTime.class);
                return new SupportRequest(
                        id,
                        orderId,
                        customOrderId,
                        result.getString("request_type"),
                        result.getString("description"),
                        result.getString("status"),
                        result.getString("resolution"),
                        userId == null ? result.getString("resolver_name") : null,
                        resolvedAt == null ? null : resolvedAt.toInstant().toString(),
                        result.getObject("created_at", OffsetDateTime.class)
                                .toInstant()
                                .toString(),
                        target,
                        userId == null
                                ? new SupportRequest.Customer(
                                        result.getLong("user_id"),
                                        result.getString("customer_name"),
                                        result.getString("customer_email"))
                                : null,
                        refunds);
            }
        }
    }

    private static SupportRequest.Target target(
            Connection connection, String sql, long id, BigDecimal paid, List<Refund> refunds) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new SQLException("Destino inexistente.", "23503");
                return new SupportRequest.Target(
                        result.getString("status"),
                        result.getString("fulfillment_method"),
                        result.getBigDecimal("total"),
                        paid,
                        Refunds.refunded(refunds));
            }
        }
    }

    private static void lock(Connection connection, String value) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, value);
            statement.executeQuery().close();
        }
    }

    private static ApiException closed() {
        return new ApiException(409, "SUPPORT_REQUEST_CLOSED", "Esta solicitação já foi encerrada.");
    }

    private static ApiException notFound() {
        return new ApiException(404, "SUPPORT_REQUEST_NOT_FOUND", "Solicitação de atendimento não encontrada.");
    }
}
