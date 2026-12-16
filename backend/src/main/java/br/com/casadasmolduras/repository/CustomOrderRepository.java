package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import br.com.casadasmolduras.service.CustomOrderHashes;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

public class CustomOrderRepository {
    public record Approval(CustomOrder order, boolean replayed) {}

    public static final Set<String> STATUSES = Set.of(
            "AWAITING_DEPOSIT",
            "IN_PRODUCTION",
            "AWAITING_BALANCE",
            "READY_FOR_PICKUP",
            "READY_FOR_DELIVERY",
            "OUT_FOR_DELIVERY",
            "COMPLETED",
            "CANCELLED");
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final BigDecimal LIMIT = new BigDecimal("9999999999.99");
    private static final String SELECT = """
        SELECT o.*, r.revision_number, r.specifications, q.product_type, q.user_id AS customer_id, u.name AS customer_name, u.email AS customer_email
        FROM public.custom_orders o JOIN public.quote_revisions r ON r.id = o.quote_revision_id
        JOIN public.quotes q ON q.id = o.quote_id JOIN public.users u ON u.id = q.user_id
        """;
    private final CheckoutSettings settings;

    public CustomOrderRepository(CheckoutSettings settings) {
        this.settings = settings;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public static BigDecimal[] split(BigDecimal total, BigDecimal percentage) {
        BigDecimal deposit = total.multiply(percentage).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        if (deposit.signum() <= 0) deposit = new BigDecimal("0.01").min(total);
        return new BigDecimal[] {deposit, total.subtract(deposit).setScale(2, RoundingMode.UNNECESSARY)};
    }

    public ApprovalReview review(long userId, long quoteId, ApprovalRequest request) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                ApprovalReview review =
                        terms(connection, userId, quoteId, request, false).review();
                connection.commit();
                return review;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private record Terms(ApprovalReview review, long revisionId) {}

    private Terms terms(Connection connection, long userId, long quoteId, ApprovalRequest request, boolean lock)
            throws SQLException {
        String status;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT status FROM public.quotes WHERE id = ? AND user_id = ?" + (lock ? " FOR UPDATE" : ""))) {
            statement.setLong(1, quoteId);
            statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw quoteNotFound();
                status = result.getString(1);
            }
        }
        if (status.equals("APPROVED"))
            throw new ApiException(
                    409, "QUOTE_ALREADY_APPROVED", "Esta proposta já foi aprovada e possui uma encomenda.");
        if (status.equals("EXPIRED")) throw expired();
        if (!status.equals("RESPONDED"))
            throw new ApiException(
                    409, "QUOTE_NOT_APPROVABLE", "Esta solicitação não possui proposta disponível para aprovação.");
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT id, revision_number, production_price, production_days, deposit_percentage, valid_until,
                   valid_until <= statement_timestamp() AS expired
            FROM public.quote_revisions WHERE quote_id = ? ORDER BY revision_number DESC LIMIT 1
            """)) {
            statement.setLong(1, quoteId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next())
                    throw new ApiException(
                            409,
                            "QUOTE_NOT_APPROVABLE",
                            "Esta solicitação não possui proposta disponível para aprovação.");
                if (result.getInt("revision_number") != request.revisionNumber())
                    throw new ApiException(
                            409,
                            "PROPOSAL_REVISION_CHANGED",
                            "A proposta foi atualizada. Consulte a versão vigente antes de aprovar.");
                if (result.getBoolean("expired")) throw expired();
                BigDecimal price = result.getBigDecimal("production_price").setScale(2);
                BigDecimal percentage =
                        result.getBigDecimal("deposit_percentage").setScale(2);
                int days = result.getInt("production_days");
                String validUntil = result.getObject("valid_until", OffsetDateTime.class)
                        .toInstant()
                        .toString();
                BigDecimal fee = settings.shippingFee(request.fulfillmentMethod(), request.deliveryZone());
                BigDecimal total = price.add(fee);
                if (total.compareTo(LIMIT) > 0)
                    throw new ApiException(
                            400, "ORDER_LIMIT_EXCEEDED", "O total ultrapassa o limite permitido por encomenda.");
                BigDecimal[] parts = split(total, percentage);
                long revisionId = result.getLong("id");
                String hash = CustomOrderHashes.review(
                        userId, quoteId, revisionId, request, price, days, fee, percentage, validUntil);
                return new Terms(
                        new ApprovalReview(
                                quoteId,
                                request.revisionNumber(),
                                request.fulfillmentMethod(),
                                request.recipientName(),
                                request.deliveryZone(),
                                request.deliveryAddress(),
                                price,
                                days,
                                fee,
                                total,
                                percentage,
                                parts[0],
                                parts[1],
                                validUntil,
                                hash),
                        revisionId);
            }
        }
    }

    public Approval approve(long userId, long quoteId, ApprovalRequest request, String reviewHash, UUID key)
            throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                String requestHash = CustomOrderHashes.submission(userId, quoteId, request, reviewHash);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT o.id, o.request_hash, q.user_id FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE o.idempotency_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("user_id") != userId)
                                throw new ApiException(
                                        409,
                                        "IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra aprovação.");
                            if (!requestHash.equals(result.getString("request_hash")))
                                throw new ApiException(
                                        409,
                                        "IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra aprovação.");
                            CustomOrder existing = detail(connection, userId, result.getLong("id"));
                            connection.commit();
                            return new Approval(existing, true);
                        }
                    }
                }
                Terms terms = terms(connection, userId, quoteId, request, true);
                ApprovalReview review = terms.review();
                if (!review.reviewHash().equals(reviewHash))
                    throw new ApiException(
                            409,
                            "APPROVAL_CHANGED",
                            "As condições da encomenda mudaram. Revise novamente antes de aprovar.");
                long orderId;
                try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.custom_orders (quote_id, quote_revision_id, fulfillment_method, recipient_name, delivery_zone, delivery_address,
                      production_price, production_days, shipping_fee, total, deposit_percentage, idempotency_key, request_hash)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id, deposit_amount, balance_amount
                    """)) {
                    statement.setLong(1, quoteId);
                    statement.setLong(2, terms.revisionId());
                    statement.setString(3, request.fulfillmentMethod());
                    statement.setString(4, request.recipientName());
                    statement.setString(5, request.deliveryZone());
                    statement.setString(6, request.deliveryAddress());
                    statement.setBigDecimal(7, review.productionPrice());
                    statement.setInt(8, review.productionDays());
                    statement.setBigDecimal(9, review.shippingFee());
                    statement.setBigDecimal(10, review.total());
                    statement.setBigDecimal(11, review.depositPercentage());
                    statement.setObject(12, key);
                    statement.setString(13, requestHash);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        orderId = result.getLong(1);
                        if (result.getBigDecimal(2) == null
                                || result.getBigDecimal(3) == null
                                || result.getBigDecimal(2).compareTo(review.depositAmount()) != 0
                                || result.getBigDecimal(3).compareTo(review.balanceAmount()) != 0)
                            throw new SQLException("Sinal ou saldo divergente do cálculo do banco.", "23514");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE public.quotes SET status = 'APPROVED' WHERE id = ? AND status = 'RESPONDED'")) {
                    statement.setLong(1, quoteId);
                    if (statement.executeUpdate() != 1) throw new SQLException("Orçamento inconsistente.", "23514");
                }
                history(
                        connection,
                        orderId,
                        userId,
                        null,
                        "AWAITING_DEPOSIT",
                        "Proposta versão " + request.revisionNumber()
                                + " aprovada pelo cliente; encomenda aguardando sinal.");
                CustomOrder order = detail(connection, userId, orderId);
                connection.commit();
                return new Approval(order, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public CustomOrder findForCustomer(long userId, long id) throws SQLException {
        return find(userId, id);
    }

    public CustomOrder findForAdmin(long id) throws SQLException {
        return find(null, id);
    }

    protected CustomOrder find(Long userId, long id) throws SQLException {
        try (Connection connection = open()) {
            return detail(connection, userId, id);
        }
    }

    public CustomOrder findByQuoteForCustomer(long userId, long quoteId) throws SQLException {
        return findByQuote(userId, quoteId);
    }

    public CustomOrder findByQuoteForAdmin(long quoteId) throws SQLException {
        return findByQuote(null, quoteId);
    }

    protected CustomOrder findByQuote(Long userId, long quoteId) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT o.id FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE o.quote_id = ?"
                                + (userId == null ? "" : " AND q.user_id = ?"))) {
                    statement.setLong(1, quoteId);
                    if (userId != null) statement.setLong(2, userId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        id = result.getLong(1);
                    }
                }
                CustomOrder order = detail(connection, userId, id);
                connection.commit();
                return order;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public CustomOrder findByKey(long userId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT o.id FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE q.user_id = ? AND o.idempotency_key = ?")) {
                    statement.setLong(1, userId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        id = result.getLong(1);
                    }
                }
                CustomOrder order = detail(connection, userId, id);
                connection.commit();
                return order;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public CustomOrderPage listForCustomer(long userId, int page) throws SQLException {
        return list(userId, null, page);
    }

    public CustomOrderPage listForAdmin(String status, int page) throws SQLException {
        return list(null, status, page);
    }

    protected CustomOrderPage list(Long userId, String status, int page) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                List<String> where = new ArrayList<>();
                List<Object> args = new ArrayList<>();
                if (userId != null) {
                    where.add("q.user_id = ?");
                    args.add(userId);
                }
                if (status != null) {
                    where.add("o.status = ?");
                    args.add(status);
                }
                String sql = SELECT + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where))
                        + " ORDER BY o.id DESC LIMIT 21 OFFSET ?";
                List<CustomOrder> items = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    int index = 1;
                    for (Object arg : args) statement.setObject(index++, arg);
                    statement.setLong(index, (long) (page - 1) * 20);
                    try (ResultSet result = statement.executeQuery()) {
                        while (result.next()) items.add(map(result, userId == null, List.of(), List.of(), List.of()));
                    }
                }
                boolean more = items.size() > 20;
                if (more) items.removeLast();
                connection.commit();
                return new CustomOrderPage(List.copyOf(items), page, 20, more);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public CustomOrder cancel(long userId, long orderId) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                String status;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT o.status FROM public.custom_orders o JOIN public.quotes q ON q.id = o.quote_id WHERE o.id = ? AND q.user_id = ? FOR UPDATE OF o")) {
                    statement.setLong(1, orderId);
                    statement.setLong(2, userId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        status = result.getString(1);
                    }
                }
                if (!status.equals("CANCELLED")) {
                    if (!status.equals("AWAITING_DEPOSIT"))
                        throw new ApiException(
                                409,
                                "CUSTOM_ORDER_NOT_CANCELLABLE",
                                "Depois do pagamento do sinal, o cancelamento é analisado pelo atendimento.");
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE public.custom_orders SET status = 'CANCELLED' WHERE id = ? AND status = 'AWAITING_DEPOSIT'")) {
                        statement.setLong(1, orderId);
                        if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
                    }
                    history(
                            connection,
                            orderId,
                            userId,
                            "AWAITING_DEPOSIT",
                            "CANCELLED",
                            "Encomenda cancelada pelo cliente antes do pagamento do sinal.");
                }
                CustomOrder order = detail(connection, userId, orderId);
                connection.commit();
                return order;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public record Transition(CustomOrder order, boolean replayed) {}

    public Transition transition(long actorId, long orderId, UUID key, CustomOrderTransitionRequest request)
            throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockTransition(connection, key);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT custom_order_id, performed_by, previous_status, new_status, reason FROM public.custom_order_history WHERE operation_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("custom_order_id") != orderId
                                    || !Objects.equals(result.getObject("performed_by", Long.class), actorId)
                                    || !Objects.equals(result.getString("previous_status"), request.expectedStatus())
                                    || !Objects.equals(result.getString("new_status"), request.newStatus())
                                    || !Objects.equals(result.getString("reason"), request.reason()))
                                throw new ApiException(
                                        409,
                                        "TRANSITION_IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outra atualização de encomenda.");
                            CustomOrder current = detail(connection, null, orderId);
                            connection.commit();
                            return new Transition(current, true);
                        }
                    }
                }
                String current, method;
                BigDecimal deposit, balance;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT status, fulfillment_method, deposit_amount, balance_amount FROM public.custom_orders WHERE id = ? FOR UPDATE")) {
                    statement.setLong(1, orderId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        current = result.getString("status");
                        method = result.getString("fulfillment_method");
                        deposit = result.getBigDecimal("deposit_amount");
                        balance = result.getBigDecimal("balance_amount");
                    }
                }
                if (!current.equals(request.expectedStatus()))
                    throw new ApiException(
                            409,
                            "CUSTOM_ORDER_STATUS_CHANGED",
                            "A encomenda foi atualizada por outra operação. Confira a situação atual antes de continuar.");
                if (!CustomOrderTransitions.allowed(current, method, balance).contains(request.newStatus()))
                    throw new ApiException(
                            409,
                            "INVALID_CUSTOM_ORDER_TRANSITION",
                            "Esta etapa não é permitida para a situação e o recebimento da encomenda.");
                boolean cancellation = request.newStatus().equals("CANCELLED");
                if (!cancellation && !approved(connection, orderId, "DEPOSIT", deposit))
                    throw new ApiException(
                            409,
                            "CUSTOM_ORDER_PAYMENT_REQUIRED",
                            "A encomenda precisa ter o sinal aprovado para avançar.");
                if (!cancellation
                        && !current.equals("IN_PRODUCTION")
                        && balance.signum() > 0
                        && !approved(connection, orderId, "BALANCE", balance))
                    throw new ApiException(
                            409,
                            "CUSTOM_ORDER_PAYMENT_REQUIRED",
                            "A encomenda precisa ter o saldo aprovado para avançar.");
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE public.custom_orders SET status = ? WHERE id = ? AND status = ?")) {
                    statement.setString(1, request.newStatus());
                    statement.setLong(2, orderId);
                    statement.setString(3, current);
                    if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO public.custom_order_history (custom_order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, ?, ?, ?)")) {
                    statement.setLong(1, orderId);
                    statement.setLong(2, actorId);
                    statement.setString(3, current);
                    statement.setString(4, request.newStatus());
                    statement.setString(5, request.reason());
                    statement.setObject(6, key);
                    statement.executeUpdate();
                }
                CustomOrder updated = detail(connection, null, orderId);
                connection.commit();
                return new Transition(updated, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Transition findTransition(long actorId, long orderId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockTransition(connection, key);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM public.custom_order_history WHERE custom_order_id = ? AND performed_by = ? AND operation_key = ?")) {
                    statement.setLong(1, orderId);
                    statement.setLong(2, actorId);
                    statement.setObject(3, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next())
                            throw new ApiException(404, "TRANSITION_NOT_FOUND", "Atualização não encontrada.");
                    }
                }
                CustomOrder current = detail(connection, null, orderId);
                connection.commit();
                return new Transition(current, true);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    static boolean approved(Connection connection, long orderId, String installment, BigDecimal amount)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM public.custom_order_payments WHERE custom_order_id = ? AND installment_type = ? AND status = 'APPROVED' AND amount = ?")) {
            statement.setLong(1, orderId);
            statement.setString(2, installment);
            statement.setBigDecimal(3, amount);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void lockTransition(Connection connection, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "custom-order-transition:" + key);
            statement.executeQuery().close();
        }
    }

    static CustomOrder detail(Connection connection, Long userId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                SELECT + " WHERE o.id = ?" + (userId == null ? "" : " AND q.user_id = ?"))) {
            statement.setLong(1, id);
            if (userId != null) statement.setLong(2, userId);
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
                        while (entry.next())
                            history.add(new CustomOrder.HistoryEntry(
                                    entry.getString("previous_status"),
                                    entry.getString("new_status"),
                                    entry.getString("reason"),
                                    userId == null ? entry.getString("actor_name") : null,
                                    entry.getObject("created_at", OffsetDateTime.class)
                                            .toInstant()
                                            .toString()));
                    }
                }
                List<CustomOrderPayment> payments = new ArrayList<>();
                try (PreparedStatement rows = connection.prepareStatement(
                        "SELECT * FROM public.custom_order_payments WHERE custom_order_id = ? ORDER BY id DESC")) {
                    rows.setLong(1, id);
                    try (ResultSet row = rows.executeQuery()) {
                        while (row.next()) payments.add(payment(row));
                    }
                }
                return map(
                        result,
                        userId == null,
                        List.copyOf(history),
                        List.copyOf(payments),
                        Refunds.forCustomOrder(connection, id));
            }
        }
    }

    static CustomOrderPayment payment(ResultSet row) throws SQLException {
        return new CustomOrderPayment(
                row.getLong("id"),
                row.getLong("custom_order_id"),
                row.getString("installment_type"),
                row.getString("payment_method"),
                row.getString("status"),
                row.getBigDecimal("amount"),
                row.getString("failure_code"),
                row.getObject("created_at", OffsetDateTime.class).toInstant().toString(),
                row.getString("provider"));
    }

    public static LocalDate readyDate(OffsetDateTime start, int days) {
        LocalDate date = start.atZoneSameInstant(ZONE).toLocalDate();
        for (int counted = 0; counted < days; ) {
            date = date.plusDays(1);
            if (date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY) counted++;
        }
        return date;
    }

    private static CustomOrder map(
            ResultSet result,
            boolean admin,
            List<CustomOrder.HistoryEntry> history,
            List<CustomOrderPayment> payments,
            List<Refund> refunds)
            throws SQLException {
        OffsetDateTime started = result.getObject("production_started_at", OffsetDateTime.class);
        String status = result.getString("status"), method = result.getString("fulfillment_method");
        BigDecimal balance = result.getBigDecimal("balance_amount");
        return new CustomOrder(
                result.getLong("id"),
                result.getLong("quote_id"),
                result.getInt("revision_number"),
                status,
                result.getString("product_type"),
                result.getString("specifications"),
                method,
                result.getString("recipient_name"),
                result.getString("delivery_zone"),
                result.getString("delivery_address"),
                result.getBigDecimal("production_price"),
                result.getInt("production_days"),
                result.getBigDecimal("shipping_fee"),
                result.getBigDecimal("total"),
                result.getBigDecimal("deposit_percentage"),
                result.getBigDecimal("deposit_amount"),
                balance,
                result.getObject("accepted_at", OffsetDateTime.class)
                        .toInstant()
                        .toString(),
                started == null ? null : started.toInstant().toString(),
                started == null
                        ? null
                        : readyDate(started, result.getInt("production_days")).toString(),
                admin
                        ? new CustomOrder.Customer(
                                result.getLong("customer_id"),
                                result.getString("customer_name"),
                                result.getString("customer_email"))
                        : null,
                history,
                payments,
                admin ? CustomOrderTransitions.allowed(status, method, balance) : null,
                refunds);
    }

    static void history(Connection connection, long orderId, Long userId, String previous, String next, String reason)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO public.custom_order_history (custom_order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, ?, ?, ?)")) {
            statement.setLong(1, orderId);
            statement.setObject(2, userId, Types.BIGINT);
            statement.setString(3, previous);
            statement.setString(4, next);
            statement.setString(5, reason);
            statement.setObject(6, UUID.randomUUID());
            statement.executeUpdate();
        }
    }

    private static void lockKey(Connection connection, long userId, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "custom:" + key);
            statement.executeQuery().close();
        }
    }

    private static ApiException expired() {
        return new ApiException(
                409, "PROPOSAL_EXPIRED", "A validade desta proposta terminou. Solicite uma nova versão à loja.");
    }

    private static ApiException quoteNotFound() {
        return new ApiException(404, "QUOTE_NOT_FOUND", "Solicitação de orçamento não encontrada.");
    }

    private static ApiException notFound() {
        return new ApiException(404, "CUSTOM_ORDER_NOT_FOUND", "Encomenda não encontrada.");
    }
}
