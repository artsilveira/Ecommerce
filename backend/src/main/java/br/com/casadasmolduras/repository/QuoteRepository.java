package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class QuoteRepository {
    public static final int MAX_QUOTES_PER_DAY = 5;

    public record Creation(QuoteDetail quote, boolean replayed) {}

    private static final String SELECT = """
        SELECT q.id, q.user_id, q.product_type, q.width_cm, q.height_cm, q.measurement_reference,
               q.desired_finish, q.requires_printing, q.notes, q.status, q.cancellation_reason, q.created_at,
               u.name AS customer_name, u.email AS customer_email
        FROM public.quotes q JOIN public.users u ON u.id = q.user_id
        """;

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Creation create(long userId, UUID key, QuoteRequest request) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                QuoteDetail existing = byKey(connection, userId, key);
                if (existing != null) {
                    if (!existing.request().equals(request))
                        throw new ApiException(
                                409,
                                "QUOTE_IDEMPOTENCY_CONFLICT",
                                "Esta confirmação já está associada a outra solicitação.");
                    connection.commit();
                    return new Creation(existing, true);
                }
                ensureDailyLimit(connection, userId);
                long id;
                try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.quotes
                      (user_id, product_type, width_cm, height_cm, measurement_reference, desired_finish, requires_printing, notes, idempotency_key)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                    """)) {
                    statement.setLong(1, userId);
                    statement.setString(2, request.productType());
                    statement.setBigDecimal(3, request.widthCm());
                    statement.setBigDecimal(4, request.heightCm());
                    statement.setString(5, request.measurementReference());
                    statement.setString(6, request.desiredFinish());
                    statement.setBoolean(7, request.requiresPrinting());
                    statement.setString(8, request.notes());
                    statement.setObject(9, key);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        id = result.getLong(1);
                    }
                }
                QuoteDetail created = find(connection, userId, id);
                connection.commit();
                return new Creation(created, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public QuoteDetail findForCustomer(long userId, long id) throws SQLException {
        return find(userId, id);
    }

    public QuoteDetail findForAdmin(long id) throws SQLException {
        return find(null, id);
    }

    protected QuoteDetail find(Long userId, long id) throws SQLException {
        try (Connection connection = open()) {
            return find(connection, userId, id);
        }
    }

    public QuoteDetail findByKey(long userId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                QuoteDetail result = byKey(connection, userId, key);
                if (result == null) throw notFound();
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public QuotePage listForCustomer(long userId, QuoteFilter filter) throws SQLException {
        return list(userId, filter);
    }

    public QuotePage listForAdmin(QuoteFilter filter) throws SQLException {
        return list(null, filter);
    }

    protected QuotePage list(Long userId, QuoteFilter filter) throws SQLException {
        String sql = SELECT + " WHERE 1=1" + (userId == null ? "" : " AND q.user_id = ?")
                + (filter.status() == null ? "" : " AND q.status = ?") + " ORDER BY q.id DESC LIMIT 21 OFFSET ?";
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            if (userId != null) statement.setLong(parameter++, userId);
            if (filter.status() != null) statement.setString(parameter++, filter.status());
            statement.setLong(parameter, (long) (filter.page() - 1) * 20);
            List<QuoteDetail> items = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) items.add(map(result));
            }
            boolean more = items.size() > 20;
            if (more) items.removeLast();
            return new QuotePage(items, filter.page(), 20, more);
        }
    }

    private static QuoteDetail find(Connection connection, Long userId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                SELECT + " WHERE q.id = ?" + (userId == null ? "" : " AND q.user_id = ?"))) {
            statement.setLong(1, id);
            if (userId != null) statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                return map(result);
            }
        }
    }

    private static QuoteDetail byKey(Connection connection, long userId, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement(SELECT + " WHERE q.user_id = ? AND q.idempotency_key = ?")) {
            statement.setLong(1, userId);
            statement.setObject(2, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? map(result) : null;
            }
        }
    }

    private static QuoteDetail map(ResultSet result) throws SQLException {
        var width = result.getBigDecimal("width_cm");
        var height = result.getBigDecimal("height_cm");
        boolean manual = width.compareTo(java.math.BigDecimal.TEN) < 0
                || width.compareTo(new java.math.BigDecimal("100")) > 0
                || height.compareTo(java.math.BigDecimal.TEN) < 0
                || height.compareTo(new java.math.BigDecimal("100")) > 0;
        return new QuoteDetail(
                result.getLong("id"),
                result.getString("product_type"),
                width,
                height,
                result.getString("measurement_reference"),
                result.getString("desired_finish"),
                result.getBoolean("requires_printing"),
                result.getString("notes"),
                result.getString("status"),
                result.getString("cancellation_reason"),
                result.getObject("created_at", OffsetDateTime.class).toInstant().toString(),
                manual,
                new QuoteDetail.Customer(
                        result.getLong("user_id"),
                        result.getString("customer_name"),
                        result.getString("customer_email")));
    }

    private static void ensureDailyLimit(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "quotes:" + userId);
            statement.executeQuery().close();
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT count(*) FROM public.quotes WHERE user_id = ? AND created_at > CURRENT_TIMESTAMP - interval '1 day'")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                if (result.getInt(1) >= MAX_QUOTES_PER_DAY)
                    throw new ApiException(
                            429,
                            "TOO_MANY_QUOTES",
                            "Você já pediu " + MAX_QUOTES_PER_DAY
                                    + " orçamentos nas últimas 24 horas. Aguarde a resposta da loja ou fale com ela pelos contatos do site.");
            }
        }
    }

    private static void lockKey(Connection connection, long userId, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "quote:" + userId + ":" + key);
            statement.executeQuery().close();
        }
    }

    private static ApiException notFound() {
        return new ApiException(404, "QUOTE_NOT_FOUND", "Solicitação de orçamento não encontrada.");
    }
}
