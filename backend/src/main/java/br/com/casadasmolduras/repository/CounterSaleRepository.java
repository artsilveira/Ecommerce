package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.CounterSale;
import br.com.casadasmolduras.model.CounterSaleRequest;
import br.com.casadasmolduras.service.CounterSaleHashes;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.text.NumberFormat;
import java.time.OffsetDateTime;
import java.util.*;

public class CounterSaleRepository {
    public static final int PAGE_SIZE = 20;

    public record Result(CounterSale sale, boolean replayed) {}

    private record Stock(
            long id,
            String productName,
            String sku,
            String finish,
            BigDecimal widthCm,
            BigDecimal heightCm,
            String reference,
            BigDecimal price,
            int available) {}

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Result create(long actorId, UUID key, CounterSaleRequest request) throws SQLException {
        String hash = CounterSaleHashes.request(actorId, request);
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement =
                        connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
                    statement.setString(1, "counter-sale:" + key);
                    statement.executeQuery().close();
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, performed_by, request_hash FROM public.counter_sales WHERE idempotency_key = ?")) {
                    statement.setObject(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (result.getLong("performed_by") != actorId
                                    || !result.getString("request_hash").equals(hash)) throw conflict();
                            CounterSale existing = find(connection, result.getLong("id"));
                            connection.commit();
                            return new Result(existing, true);
                        }
                    }
                }
                Map<Long, Stock> stock = lock(connection, request.items());
                BigDecimal total = new BigDecimal("0.00");
                for (CounterSaleRequest.Item item : request.items()) {
                    Stock variant = stock.get(item.variantId());
                    if (variant.available() < item.quantity())
                        throw new CheckoutException(
                                409,
                                "INSUFFICIENT_STOCK",
                                "Estoque insuficiente para " + variant.sku() + ": " + Math.max(variant.available(), 0)
                                        + " unidades disponíveis. Unidades reservadas para pedidos não podem ser vendidas no balcão.");
                    total = total.add(variant.price().multiply(BigDecimal.valueOf(item.quantity())));
                }
                if (total.compareTo(new BigDecimal("9999999999.99")) > 0)
                    throw new CheckoutException(
                            400, "COUNTER_SALE_LIMIT_EXCEEDED", "O total ultrapassa o limite permitido por venda.");
                if (total.compareTo(request.expectedTotal()) != 0)
                    throw new CheckoutException(
                            409,
                            "COUNTER_SALE_PRICE_CHANGED",
                            "Os preços mudaram desde a montagem da venda. Total atual: "
                                    + NumberFormat.getCurrencyInstance(Locale.of("pt", "BR"))
                                            .format(total) + ". Revise e confirme novamente.");
                long id;
                try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.counter_sales (performed_by, customer_name, payment_method, total, notes, idempotency_key, request_hash)
                    VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                    """)) {
                    statement.setLong(1, actorId);
                    statement.setString(2, request.customerName());
                    statement.setString(3, request.paymentMethod());
                    statement.setBigDecimal(4, total);
                    statement.setString(5, request.notes());
                    statement.setObject(6, key);
                    statement.setString(7, hash);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        id = result.getLong(1);
                    }
                }
                for (CounterSaleRequest.Item item : request.items()) {
                    Stock variant = stock.get(item.variantId());
                    try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO public.counter_sale_items (counter_sale_id, product_variant_id, product_name, sku, finish, width_cm, height_cm, measurement_reference, quantity, unit_price)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                        statement.setLong(1, id);
                        statement.setLong(2, variant.id());
                        statement.setString(3, variant.productName());
                        statement.setString(4, variant.sku());
                        statement.setString(5, variant.finish());
                        statement.setBigDecimal(6, variant.widthCm());
                        statement.setBigDecimal(7, variant.heightCm());
                        statement.setString(8, variant.reference());
                        statement.setInt(9, item.quantity());
                        statement.setBigDecimal(10, variant.price());
                        statement.executeUpdate();
                    }
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE public.product_variants SET stock_quantity = stock_quantity - ? WHERE id = ? AND stock_quantity - reserved_quantity >= ?")) {
                        statement.setInt(1, item.quantity());
                        statement.setLong(2, variant.id());
                        statement.setInt(3, item.quantity());
                        if (statement.executeUpdate() != 1) throw new SQLException("Estoque inconsistente.", "23514");
                    }
                    try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO public.stock_movements (product_variant_id, counter_sale_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key)
                        VALUES (?, ?, ?, 'COUNTER_SALE', ?, 0, ?, ?)
                        """)) {
                        statement.setLong(1, variant.id());
                        statement.setLong(2, id);
                        statement.setLong(3, actorId);
                        statement.setInt(4, -item.quantity());
                        statement.setString(5, "Venda de balcão #" + id + ".");
                        statement.setObject(
                                6,
                                UUID.nameUUIDFromBytes(
                                        ("counter-sale:" + key + ":" + variant.id()).getBytes(StandardCharsets.UTF_8)));
                        statement.executeUpdate();
                    }
                }
                CounterSale sale = find(connection, id);
                connection.commit();
                return new Result(sale, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                if (exception instanceof SQLException sql && "23505".equals(sql.getSQLState())) throw conflict();
                throw exception;
            }
        }
    }

    public CounterSale find(long id) throws SQLException {
        try (Connection connection = open()) {
            return find(connection, id);
        }
    }

    public Result findByKey(long actorId, UUID key) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM public.counter_sales WHERE idempotency_key = ? AND performed_by = ?")) {
            statement.setObject(1, key);
            statement.setLong(2, actorId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                return new Result(find(connection, result.getLong(1)), true);
            }
        }
    }

    public CounterSale.Page list(int page) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement("""
            SELECT s.id, s.created_at, u.name AS performer_name, s.customer_name, s.payment_method, s.total,
                   count(i.id) AS items, COALESCE(sum(i.quantity), 0) AS units
            FROM public.counter_sales s JOIN public.users u ON u.id = s.performed_by
            LEFT JOIN public.counter_sale_items i ON i.counter_sale_id = s.id
            GROUP BY s.id, u.name ORDER BY s.created_at DESC, s.id DESC LIMIT ? OFFSET ?
            """)) {
            statement.setInt(1, PAGE_SIZE + 1);
            statement.setLong(2, (long) (page - 1) * PAGE_SIZE);
            List<CounterSale.Summary> items = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    items.add(new CounterSale.Summary(
                            result.getLong("id"),
                            timestamp(result),
                            result.getString("performer_name"),
                            result.getString("customer_name"),
                            result.getString("payment_method"),
                            result.getBigDecimal("total"),
                            result.getInt("items"),
                            result.getInt("units")));
            }
            boolean more = items.size() > PAGE_SIZE;
            if (more) items.removeLast();
            return new CounterSale.Page(items, page, PAGE_SIZE, more);
        }
    }

    private static Map<Long, Stock> lock(Connection connection, List<CounterSaleRequest.Item> items)
            throws SQLException {
        String placeholders = String.join(",", Collections.nCopies(items.size(), "?"));
        Map<Long, Stock> stock = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT v.id, p.name, v.sku, v.finish, v.width_cm, v.height_cm, v.measurement_reference, v.price, v.stock_quantity - v.reserved_quantity AS available
            FROM public.product_variants v JOIN public.products p ON p.id = v.product_id
            WHERE v.id IN (%s) ORDER BY v.id FOR UPDATE OF v
            """.formatted(placeholders))) {
            for (int index = 0; index < items.size(); index++)
                statement.setLong(index + 1, items.get(index).variantId());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    stock.put(
                            result.getLong("id"),
                            new Stock(
                                    result.getLong("id"),
                                    result.getString("name"),
                                    result.getString("sku"),
                                    result.getString("finish"),
                                    result.getBigDecimal("width_cm").setScale(2),
                                    result.getBigDecimal("height_cm").setScale(2),
                                    result.getString("measurement_reference"),
                                    result.getBigDecimal("price").setScale(2),
                                    result.getInt("available")));
            }
        }
        if (stock.size() != items.size())
            throw new CheckoutException(
                    404,
                    "VARIANT_NOT_FOUND",
                    "Uma das variações não foi encontrada. Atualize a busca e monte a venda novamente.");
        return stock;
    }

    private static CounterSale find(Connection connection, long id) throws SQLException {
        CounterSale sale;
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT s.id, s.performed_by, u.name AS performer_name, s.customer_name, s.payment_method, s.total, s.notes, s.created_at
            FROM public.counter_sales s JOIN public.users u ON u.id = s.performed_by WHERE s.id = ?
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                sale = new CounterSale(
                        result.getLong("id"),
                        result.getLong("performed_by"),
                        result.getString("performer_name"),
                        result.getString("customer_name"),
                        result.getString("payment_method"),
                        result.getBigDecimal("total"),
                        result.getString("notes"),
                        timestamp(result),
                        List.of());
            }
        }
        List<CounterSale.Line> lines = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT i.product_variant_id, i.product_name, i.sku, i.finish, i.width_cm, i.height_cm, i.measurement_reference, i.quantity, i.unit_price, i.line_total,
                   v.stock_quantity - v.reserved_quantity AS available
            FROM public.counter_sale_items i JOIN public.product_variants v ON v.id = i.product_variant_id
            WHERE i.counter_sale_id = ? ORDER BY i.id
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    int available = result.getInt("available");
                    lines.add(new CounterSale.Line(
                            result.getLong("product_variant_id"),
                            result.getString("product_name"),
                            result.getString("sku"),
                            result.getString("finish"),
                            result.getBigDecimal("width_cm"),
                            result.getBigDecimal("height_cm"),
                            result.getString("measurement_reference"),
                            result.getInt("quantity"),
                            result.getBigDecimal("unit_price"),
                            result.getBigDecimal("line_total"),
                            available,
                            available < 3));
                }
            }
        }
        return new CounterSale(
                sale.id(),
                sale.performedBy(),
                sale.performerName(),
                sale.customerName(),
                sale.paymentMethod(),
                sale.total(),
                sale.notes(),
                sale.createdAt(),
                List.copyOf(lines));
    }

    private static String timestamp(ResultSet result) throws SQLException {
        return result.getObject("created_at", OffsetDateTime.class).toInstant().toString();
    }

    private static CheckoutException notFound() {
        return new CheckoutException(404, "COUNTER_SALE_NOT_FOUND", "Venda de balcão não encontrada.");
    }

    private static CheckoutException conflict() {
        return new CheckoutException(
                409, "COUNTER_SALE_IDEMPOTENCY_CONFLICT", "Esta confirmação já está associada a outra venda.");
    }
}
