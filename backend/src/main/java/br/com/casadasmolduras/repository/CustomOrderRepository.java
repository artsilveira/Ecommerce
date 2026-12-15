package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.service.CustomOrderHashes;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

/** Proposal approval and custom orders (encomendas). Custom orders never touch ready-made variant stock. */
public class CustomOrderRepository {
    public record Approval(CustomOrder order, boolean replayed) { }
    public static final Set<String> STATUSES = Set.of("AWAITING_DEPOSIT", "IN_PRODUCTION", "AWAITING_BALANCE", "READY_FOR_PICKUP",
        "READY_FOR_DELIVERY", "OUT_FOR_DELIVERY", "COMPLETED", "CANCELLED");
    private static final BigDecimal LIMIT = new BigDecimal("9999999999.99");
    private static final String SELECT = """
        SELECT o.*, r.revision_number, r.specifications, q.product_type, q.user_id AS customer_id, u.name AS customer_name, u.email AS customer_email
        FROM public.custom_orders o JOIN public.quote_revisions r ON r.id = o.quote_revision_id
        JOIN public.quotes q ON q.id = o.quote_id JOIN public.users u ON u.id = q.user_id
        """;
    private final CheckoutSettings settings;
    public CustomOrderRepository(CheckoutSettings settings) { this.settings = settings; }
    protected Connection open() throws SQLException { return DatabaseConnection.open(); }

    /** Deposit rounded half-up to cents; balance is the difference, so deposit + balance always equals total (RN19). */
    public static BigDecimal[] split(BigDecimal total, BigDecimal percentage) {
        BigDecimal deposit = total.multiply(percentage).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        if (deposit.signum() <= 0) deposit = new BigDecimal("0.01").min(total);
        return new BigDecimal[]{deposit, total.subtract(deposit).setScale(2, RoundingMode.UNNECESSARY)};
    }

    public ApprovalReview review(long userId, long quoteId, ApprovalRequest request) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true); connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); connection.setAutoCommit(false);
            try { ApprovalReview review = terms(connection, userId, quoteId, request, false).review(); connection.commit(); return review; }
            catch (SQLException | RuntimeException exception) { OrderRepository.rollback(connection, exception); throw exception; }
        }
    }
    private record Terms(ApprovalReview review, long revisionId) { }
    private Terms terms(Connection connection, long userId, long quoteId, ApprovalRequest request, boolean lock) throws SQLException {
        String status;
        try (PreparedStatement statement = connection.prepareStatement("SELECT status FROM public.quotes WHERE id = ? AND user_id = ?" + (lock ? " FOR UPDATE" : ""))) {
            statement.setLong(1, quoteId); statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) { if (!result.next()) throw quoteNotFound(); status = result.getString(1); }
        }
        if (status.equals("APPROVED")) throw new CheckoutException(409, "QUOTE_ALREADY_APPROVED", "Esta proposta já foi aprovada e possui uma encomenda.");
        if (status.equals("EXPIRED")) throw expired();
        if (!status.equals("RESPONDED")) throw new CheckoutException(409, "QUOTE_NOT_APPROVABLE", "Esta solicitação não possui proposta disponível para aprovação.");
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT id, revision_number, production_price, production_days, deposit_percentage, valid_until,
                   valid_until <= statement_timestamp() AS expired
            FROM public.quote_revisions WHERE quote_id = ? ORDER BY revision_number DESC LIMIT 1
            """)) {
            statement.setLong(1, quoteId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new CheckoutException(409, "QUOTE_NOT_APPROVABLE", "Esta solicitação não possui proposta disponível para aprovação.");
                if (result.getInt("revision_number") != request.revisionNumber()) throw new CheckoutException(409, "PROPOSAL_REVISION_CHANGED", "A proposta foi atualizada. Consulte a versão vigente antes de aprovar.");
                if (result.getBoolean("expired")) throw expired();
                BigDecimal price = result.getBigDecimal("production_price").setScale(2);
                BigDecimal percentage = result.getBigDecimal("deposit_percentage").setScale(2);
                int days = result.getInt("production_days");
                String validUntil = result.getObject("valid_until", OffsetDateTime.class).toInstant().toString();
                BigDecimal fee = settings.shippingFee(request.fulfillmentMethod(), request.deliveryZone());
                BigDecimal total = price.add(fee);
                if (total.compareTo(LIMIT) > 0) throw new CheckoutException(400, "ORDER_LIMIT_EXCEEDED", "O total ultrapassa o limite permitido por encomenda.");
                BigDecimal[] parts = split(total, percentage);
                long revisionId = result.getLong("id");
                String hash = CustomOrderHashes.review(userId, quoteId, revisionId, request, price, days, fee, percentage, validUntil);
                return new Terms(new ApprovalReview(quoteId, request.revisionNumber(), request.fulfillmentMethod(), request.recipientName(), request.deliveryZone(),
                    request.deliveryAddress(), price, days, fee, total, percentage, parts[0], parts[1], validUntil, hash), revisionId);
            }
        }
    }

    public Approval approve(long userId, long quoteId, ApprovalRequest request, String reviewHash, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                String requestHash = CustomOrderHashes.submission(userId, quoteId, request, reviewHash);
                try (PreparedStatement statement = connection.prepareStatement("SELECT o.id, o.request_hash, q.user_id FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE o.idempotency_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("user_id") != userId) throw new CheckoutException(409, "IDEMPOTENCY_CONFLICT", "Esta confirmação já está associada a outra aprovação.");
                            if (!requestHash.equals(result.getString("request_hash"))) throw new CheckoutException(409, "IDEMPOTENCY_CONFLICT", "Esta confirmação já está associada a outra aprovação.");
                            CustomOrder existing = detail(connection, userId, result.getLong("id"));
                            connection.commit(); return new Approval(existing, true);
                        }
                    }
                }
                Terms terms = terms(connection, userId, quoteId, request, true);
                ApprovalReview review = terms.review();
                if (!review.reviewHash().equals(reviewHash)) throw new CheckoutException(409, "APPROVAL_CHANGED", "As condições da encomenda mudaram. Revise novamente antes de aprovar.");
                long orderId;
                try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.custom_orders (quote_id, quote_revision_id, fulfillment_method, recipient_name, delivery_zone, delivery_address,
                      production_price, production_days, shipping_fee, total, deposit_percentage, idempotency_key, request_hash)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id, deposit_amount, balance_amount
                    """)) {
                    statement.setLong(1, quoteId); statement.setLong(2, terms.revisionId());
                    statement.setString(3, request.fulfillmentMethod()); statement.setString(4, request.recipientName());
                    statement.setString(5, request.deliveryZone()); statement.setString(6, request.deliveryAddress());
                    statement.setBigDecimal(7, review.productionPrice()); statement.setInt(8, review.productionDays()); statement.setBigDecimal(9, review.shippingFee());
                    statement.setBigDecimal(10, review.total()); statement.setBigDecimal(11, review.depositPercentage());
                    statement.setObject(12, key); statement.setString(13, requestHash);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next(); orderId = result.getLong(1);
                        // deposit_amount and balance_amount are generated by the database: they must match the reviewed amounts.
                        if (result.getBigDecimal(2) == null || result.getBigDecimal(3) == null
                                || result.getBigDecimal(2).compareTo(review.depositAmount()) != 0 || result.getBigDecimal(3).compareTo(review.balanceAmount()) != 0)
                            throw new SQLException("Sinal ou saldo divergente do cálculo do banco.", "23514");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement("UPDATE public.quotes SET status = 'APPROVED' WHERE id = ? AND status = 'RESPONDED'")) {
                    statement.setLong(1, quoteId); if (statement.executeUpdate() != 1) throw new SQLException("Orçamento inconsistente.", "23514");
                }
                history(connection, orderId, userId, null, "AWAITING_DEPOSIT", "Proposta versão " + request.revisionNumber() + " aprovada pelo cliente; encomenda aguardando sinal.");
                CustomOrder order = detail(connection, userId, orderId);
                connection.commit(); return new Approval(order, false);
            } catch (SQLException | RuntimeException exception) { OrderRepository.rollback(connection, exception); throw exception; }
        }
    }

    public CustomOrder find(Long userId, long id) throws SQLException {
        try (Connection connection = open()) { return detail(connection, userId, id); }
    }
    public CustomOrder findByQuote(Long userId, long quoteId) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true); connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); connection.setAutoCommit(false);
            try {
                long id;
                try (PreparedStatement statement = connection.prepareStatement("SELECT o.id FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE o.quote_id = ?" + (userId == null ? "" : " AND q.user_id = ?"))) {
                    statement.setLong(1, quoteId); if (userId != null) statement.setLong(2, userId);
                    try (ResultSet result = statement.executeQuery()) { if (!result.next()) throw notFound(); id = result.getLong(1); }
                }
                CustomOrder order = detail(connection, userId, id); connection.commit(); return order;
            } catch (SQLException | RuntimeException exception) { OrderRepository.rollback(connection, exception); throw exception; }
        }
    }
    public CustomOrder findByKey(long userId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                long id;
                try (PreparedStatement statement = connection.prepareStatement("SELECT o.id FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE q.user_id = ? AND o.idempotency_key = ?")) {
                    statement.setLong(1, userId); statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) { if (!result.next()) throw notFound(); id = result.getLong(1); }
                }
                CustomOrder order = detail(connection, userId, id); connection.commit(); return order;
            } catch (SQLException | RuntimeException exception) { OrderRepository.rollback(connection, exception); throw exception; }
        }
    }
    /** Customer list (userId set) or administrative list (userId null, optional status). Page size 20, newest first. */
    public CustomOrderPage list(Long userId, String status, int page) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true); connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); connection.setAutoCommit(false);
            try {
                List<String> where = new ArrayList<>(); List<Object> args = new ArrayList<>();
                if (userId != null) { where.add("q.user_id = ?"); args.add(userId); }
                if (status != null) { where.add("o.status = ?"); args.add(status); }
                String sql = SELECT + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where)) + " ORDER BY o.id DESC LIMIT 21 OFFSET ?";
                List<CustomOrder> items = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    int index = 1;
                    for (Object arg : args) statement.setObject(index++, arg);
                    statement.setLong(index, (long)(page - 1) * 20);
                    try (ResultSet result = statement.executeQuery()) { while (result.next()) items.add(map(result, userId == null, List.of())); }
                }
                boolean more = items.size() > 20; if (more) items.removeLast();
                connection.commit(); return new CustomOrderPage(List.copyOf(items), page, 20, more);
            } catch (SQLException | RuntimeException exception) { OrderRepository.rollback(connection, exception); throw exception; }
        }
    }

    static CustomOrder detail(Connection connection, Long userId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT + " WHERE o.id = ?" + (userId == null ? "" : " AND q.user_id = ?"))) {
            statement.setLong(1, id); if (userId != null) statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                List<CustomOrder.HistoryEntry> history = new ArrayList<>();
                try (PreparedStatement entries = connection.prepareStatement("""
                    SELECT h.previous_status, h.new_status, h.reason, u.name AS actor_name, h.created_at
                    FROM public.custom_order_history h LEFT JOIN public.users u ON u.id = h.performed_by
                    WHERE h.custom_order_id = ? ORDER BY h.created_at, h.id
                    """)) {
                    entries.setLong(1, id);
                    try (ResultSet entry = entries.executeQuery()) {
                        while (entry.next()) history.add(new CustomOrder.HistoryEntry(entry.getString("previous_status"), entry.getString("new_status"), entry.getString("reason"),
                            userId == null ? entry.getString("actor_name") : null, entry.getObject("created_at", OffsetDateTime.class).toInstant().toString()));
                    }
                }
                return map(result, userId == null, List.copyOf(history));
            }
        }
    }
    private static CustomOrder map(ResultSet result, boolean admin, List<CustomOrder.HistoryEntry> history) throws SQLException {
        return new CustomOrder(result.getLong("id"), result.getLong("quote_id"), result.getInt("revision_number"), result.getString("status"), result.getString("product_type"),
            result.getString("specifications"), result.getString("fulfillment_method"), result.getString("recipient_name"), result.getString("delivery_zone"),
            result.getString("delivery_address"), result.getBigDecimal("production_price"), result.getInt("production_days"), result.getBigDecimal("shipping_fee"),
            result.getBigDecimal("total"), result.getBigDecimal("deposit_percentage"), result.getBigDecimal("deposit_amount"), result.getBigDecimal("balance_amount"),
            result.getObject("accepted_at", OffsetDateTime.class).toInstant().toString(),
            admin ? new CustomOrder.Customer(result.getLong("customer_id"), result.getString("customer_name"), result.getString("customer_email")) : null, history);
    }
    static void history(Connection connection, long orderId, Long userId, String previous, String next, String reason) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO public.custom_order_history (custom_order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, ?, ?, ?)")) {
            statement.setLong(1, orderId); statement.setObject(2, userId, Types.BIGINT); statement.setString(3, previous); statement.setString(4, next);
            statement.setString(5, reason); statement.setObject(6, UUID.randomUUID()); statement.executeUpdate();
        }
    }
    private static void lockKey(Connection connection, long userId, UUID key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) { statement.setString(1, "custom:" + key); statement.executeQuery().close(); }
    }
    private static CheckoutException expired() { return new CheckoutException(409, "PROPOSAL_EXPIRED", "A validade desta proposta terminou. Solicite uma nova versão à loja."); }
    private static CheckoutException quoteNotFound() { return new CheckoutException(404, "QUOTE_NOT_FOUND", "Solicitação de orçamento não encontrada."); }
    private static CheckoutException notFound() { return new CheckoutException(404, "CUSTOM_ORDER_NOT_FOUND", "Encomenda não encontrada."); }
}
