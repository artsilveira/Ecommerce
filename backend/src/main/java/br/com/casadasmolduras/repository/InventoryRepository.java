package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.*;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class InventoryRepository {
    public record Adjustment(InventoryDetail detail, boolean replayed) {}

    private static final String ITEMS = """
        SELECT v.id AS variant_id, v.product_id, p.name AS product_name, v.sku, v.finish, v.price,
               p.is_active AS product_active, v.is_active AS variant_active, c.is_active AS category_active,
               v.stock_quantity, v.reserved_quantity
        FROM public.product_variants v
        JOIN public.products p ON p.id = v.product_id
        JOIN public.categories c ON c.id = p.category_id
        """;

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public InventoryPage list(InventoryFilter filter) throws SQLException {
        String sql = ITEMS + " WHERE 1=1"
                + (filter.q() == null
                        ? ""
                        : " AND (POSITION(LOWER(?) IN LOWER(v.sku)) > 0 OR POSITION(LOWER(?) IN LOWER(p.name)) > 0)")
                + (filter.lowStock() ? " AND v.stock_quantity - v.reserved_quantity < 3" : "")
                + " ORDER BY v.id LIMIT 21 OFFSET ?";
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            if (filter.q() != null) {
                statement.setString(parameter++, filter.q());
                statement.setString(parameter++, filter.q());
            }
            statement.setLong(parameter, (long) (filter.page() - 1) * 20);
            List<InventoryItem> items = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) items.add(item(result));
            }
            boolean more = items.size() > 20;
            if (more) items.removeLast();
            return new InventoryPage(items, filter.page(), 20, more);
        }
    }

    public InventoryDetail find(long variantId) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                InventoryDetail detail = detail(connection, variantId);
                connection.commit();
                return detail;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Adjustment adjust(long actorId, long variantId, UUID key, StockAdjustmentRequest request)
            throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, key);
                try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT product_variant_id, performed_by, order_id, movement_type, stock_delta, reserved_delta, reason
                    FROM public.stock_movements WHERE operation_key = ?
                    """)) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (!matches(result, actorId, variantId)
                                    || result.getInt("stock_delta") != request.stockDelta()
                                    || !result.getString("reason").equals(request.reason())) throw conflict();
                            lockVariant(connection, variantId, false);
                            InventoryDetail current = detail(connection, variantId);
                            connection.commit();
                            return new Adjustment(current, true);
                        }
                    }
                }
                lockVariant(connection, variantId, true);
                int stock, reserved;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT stock_quantity, reserved_quantity FROM public.product_variants WHERE id = ?")) {
                    statement.setLong(1, variantId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        stock = result.getInt("stock_quantity");
                        reserved = result.getInt("reserved_quantity");
                    }
                }
                long updatedStock = (long) stock + request.stockDelta();
                if (updatedStock < reserved)
                    throw new CheckoutException(
                            409,
                            "STOCK_RESERVED",
                            "A saída excede o estoque disponível. Unidades reservadas não podem ser removidas.");
                if (updatedStock > Integer.MAX_VALUE)
                    throw new CheckoutException(409, "STOCK_LIMIT", "O ajuste excede o limite de unidades do estoque.");
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE public.product_variants SET stock_quantity = ? WHERE id = ?")) {
                    statement.setInt(1, (int) updatedStock);
                    statement.setLong(2, variantId);
                    if (statement.executeUpdate() != 1) throw new SQLException("Variação inconsistente.", "23514");
                }
                try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.stock_movements
                      (product_variant_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key)
                    VALUES (?, ?, 'ADJUSTMENT', ?, 0, ?, ?)
                    """)) {
                    statement.setLong(1, variantId);
                    statement.setLong(2, actorId);
                    statement.setInt(3, request.stockDelta());
                    statement.setString(4, request.reason());
                    statement.setObject(5, key);
                    statement.executeUpdate();
                }
                InventoryDetail updated = detail(connection, variantId);
                connection.commit();
                return new Adjustment(updated, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                if (exception instanceof SQLException sql && "23505".equals(sql.getSQLState())) throw conflict();
                throw exception;
            }
        }
    }

    public Adjustment findByKey(long actorId, long variantId, UUID key) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, key);
                try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT product_variant_id, performed_by, order_id, movement_type, reserved_delta
                    FROM public.stock_movements WHERE operation_key = ?
                    """)) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next() || !matches(result, actorId, variantId))
                            throw new CheckoutException(
                                    404, "ADJUSTMENT_NOT_FOUND", "Ajuste não encontrado para este operador e SKU.");
                    }
                }
                lockVariant(connection, variantId, false);
                InventoryDetail current = detail(connection, variantId);
                connection.commit();
                return new Adjustment(current, true);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static boolean matches(ResultSet result, long actorId, long variantId) throws SQLException {
        return result.getLong("product_variant_id") == variantId
                && Objects.equals(result.getObject("performed_by", Long.class), actorId)
                && result.getObject("order_id") == null
                && result.getString("movement_type").equals("ADJUSTMENT")
                && result.getInt("reserved_delta") == 0;
    }

    private static InventoryDetail detail(Connection connection, long variantId) throws SQLException {
        InventoryItem item;
        try (PreparedStatement statement = connection.prepareStatement(ITEMS + " WHERE v.id = ?")) {
            statement.setLong(1, variantId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                item = item(result);
            }
        }
        List<InventoryDetail.Movement> history = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT m.id, m.order_id, m.performed_by, u.name AS actor_name, m.movement_type,
                   m.stock_delta, m.reserved_delta, m.reason, m.created_at
            FROM public.stock_movements m LEFT JOIN public.users u ON u.id = m.performed_by
            WHERE m.product_variant_id = ? ORDER BY m.id DESC LIMIT 51
            """)) {
            statement.setLong(1, variantId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    history.add(new InventoryDetail.Movement(
                            result.getLong("id"),
                            result.getObject("order_id", Long.class),
                            result.getObject("performed_by", Long.class),
                            result.getString("actor_name"),
                            result.getString("movement_type"),
                            result.getInt("stock_delta"),
                            result.getInt("reserved_delta"),
                            result.getString("reason"),
                            result.getObject("created_at", OffsetDateTime.class)
                                    .toInstant()
                                    .toString()));
            }
        }
        boolean more = history.size() > 50;
        if (more) history.removeLast();
        return new InventoryDetail(item, history, more);
    }

    private static InventoryItem item(ResultSet result) throws SQLException {
        int stock = result.getInt("stock_quantity"),
                reserved = result.getInt("reserved_quantity"),
                available = stock - reserved;
        return new InventoryItem(
                result.getLong("variant_id"),
                result.getLong("product_id"),
                result.getString("product_name"),
                result.getString("sku"),
                result.getString("finish"),
                result.getBigDecimal("price"),
                result.getBoolean("product_active"),
                result.getBoolean("variant_active"),
                result.getBoolean("category_active"),
                stock,
                reserved,
                available,
                available < 3);
    }

    private static void lockVariant(Connection connection, long id, boolean update) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id FROM public.product_variants WHERE id = ?" + (update ? " FOR UPDATE" : " FOR SHARE"))) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
            }
        }
    }

    private static void lockKey(Connection connection, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "inventory-adjustment:" + key);
            statement.executeQuery().close();
        }
    }

    private static CheckoutException notFound() {
        return new CheckoutException(404, "VARIANT_NOT_FOUND", "Variação não encontrada.");
    }

    private static CheckoutException conflict() {
        return new CheckoutException(
                409, "ADJUSTMENT_IDEMPOTENCY_CONFLICT", "Esta confirmação já está associada a outra movimentação.");
    }
}
