package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.CheckoutRequest;
import br.com.casadasmolduras.model.CheckoutReview;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.model.OrderLine;
import br.com.casadasmolduras.model.Refund;
import br.com.casadasmolduras.service.CheckoutHashes;
import java.math.BigDecimal;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class OrderRepository {
    public static final int MAX_PENDING_ORDERS = 3;
    public static final int MAX_ORDERS_PER_HOUR = 10;
    private final CheckoutSettings settings;

    public record Creation(OrderDetail order, boolean replayed) {}

    public OrderRepository(CheckoutSettings settings) {
        this.settings = settings;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public CheckoutReview review(long userId, CheckoutRequest request) throws SQLException {
        try (Connection connection = open()) {
            return review(connection, userId, request, false);
        }
    }

    private CheckoutReview review(Connection connection, long userId, CheckoutRequest request, boolean lock)
            throws SQLException {
        String placeholders =
                String.join(",", Collections.nCopies(request.items().size(), "?"));
        String sql = """
            SELECT v.id, p.name, p.material, v.sku, v.finish, v.width_cm, v.height_cm,
                   v.measurement_reference, v.price, v.stock_quantity - v.reserved_quantity AS available,
                   (v.is_active AND p.is_active AND c.is_active) AS active
            FROM public.product_variants v JOIN public.products p ON p.id = v.product_id
            JOIN public.categories c ON c.id = p.category_id
            WHERE v.id IN (%s) ORDER BY v.id
            """.formatted(placeholders) + (lock ? " FOR UPDATE OF v" : "");
        Map<Long, Integer> quantities = new HashMap<>();
        request.items().forEach(item -> quantities.put(item.variantId(), item.quantity()));
        List<OrderLine> lines = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < request.items().size(); index++)
                statement.setLong(index + 1, request.items().get(index).variantId());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    if (!result.getBoolean("active")) throw unavailable();
                    int quantity = quantities.get(result.getLong("id"));
                    if (result.getInt("available") < quantity)
                        throw new ApiException(
                                409, "INSUFFICIENT_STOCK", "Estoque insuficiente. Revise as quantidades no carrinho.");
                    BigDecimal price = result.getBigDecimal("price").setScale(2);
                    lines.add(new OrderLine(
                            result.getLong("id"),
                            result.getString("name"),
                            result.getString("sku"),
                            result.getString("material"),
                            result.getString("finish"),
                            result.getBigDecimal("width_cm").setScale(2),
                            result.getBigDecimal("height_cm").setScale(2),
                            result.getString("measurement_reference"),
                            quantity,
                            price,
                            price.multiply(BigDecimal.valueOf(quantity))));
                }
            }
        }
        if (lines.size() != request.items().size()) throw unavailable();
        BigDecimal subtotal = lines.stream().map(OrderLine::lineTotal).reduce(new BigDecimal("0.00"), BigDecimal::add);
        BigDecimal shippingFee = settings.shippingFee(request.fulfillmentMethod(), request.deliveryZone());
        BigDecimal total = subtotal.add(shippingFee);
        if (total.compareTo(new BigDecimal("9999999999.99")) > 0)
            throw new ApiException(400, "ORDER_LIMIT_EXCEEDED", "O total ultrapassa o limite permitido por pedido.");
        return new CheckoutReview(
                lines,
                request.fulfillmentMethod(),
                request.recipientName(),
                request.deliveryZone(),
                request.deliveryAddress(),
                subtotal,
                shippingFee,
                total,
                CheckoutHashes.review(userId, request, lines, shippingFee));
    }

    public Creation create(long userId, CheckoutRequest request, String reviewHash, UUID key) throws SQLException {
        expirePending();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                String requestHash = CheckoutHashes.submission(userId, request, reviewHash);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, request_hash FROM public.orders WHERE user_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, userId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) {
                            if (!requestHash.equals(result.getString("request_hash")))
                                throw new ApiException(
                                        409,
                                        "IDEMPOTENCY_CONFLICT",
                                        "Esta confirmação já está associada a outro conteúdo de pedido.");
                            OrderDetail existing = detail(connection, userId, result.getLong("id"));
                            connection.commit();
                            return new Creation(existing, true);
                        }
                    }
                }
                ensurePendingLimit(connection, userId);
                CheckoutReview review = review(connection, userId, request, true);
                if (!review.reviewHash().equals(reviewHash))
                    throw new ApiException(
                            409,
                            "CHECKOUT_CHANGED",
                            "As condições do pedido mudaram. Revise novamente antes de confirmar.");
                long orderId;
                try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.orders (user_id, fulfillment_method, recipient_name, delivery_zone, delivery_address, subtotal, shipping_fee, total, idempotency_key, request_hash)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                    """)) {
                    statement.setLong(1, userId);
                    statement.setString(2, request.fulfillmentMethod());
                    statement.setString(3, request.recipientName());
                    statement.setString(4, request.deliveryZone());
                    statement.setString(5, request.deliveryAddress());
                    statement.setBigDecimal(6, review.subtotal());
                    statement.setBigDecimal(7, review.shippingFee());
                    statement.setBigDecimal(8, review.total());
                    statement.setObject(9, key);
                    statement.setString(10, requestHash);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        orderId = result.getLong(1);
                    }
                }
                for (OrderLine line : review.items()) {
                    try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO public.order_items (order_id, product_variant_id, product_name, sku, material, finish, width_cm, height_cm, measurement_reference, quantity, unit_price)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                        statement.setLong(1, orderId);
                        statement.setLong(2, line.variantId());
                        statement.setString(3, line.productName());
                        statement.setString(4, line.sku());
                        statement.setString(5, line.material());
                        statement.setString(6, line.finish());
                        statement.setBigDecimal(7, line.widthCm());
                        statement.setBigDecimal(8, line.heightCm());
                        statement.setString(9, line.measurementReference());
                        statement.setInt(10, line.quantity());
                        statement.setBigDecimal(11, line.unitPrice());
                        statement.executeUpdate();
                    }
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE public.product_variants SET reserved_quantity = reserved_quantity + ? WHERE id = ? AND stock_quantity - reserved_quantity >= ?")) {
                        statement.setInt(1, line.quantity());
                        statement.setLong(2, line.variantId());
                        statement.setInt(3, line.quantity());
                        if (statement.executeUpdate() != 1)
                            throw new ApiException(409, "INSUFFICIENT_STOCK", "Estoque insuficiente.");
                    }
                    movement(
                            connection,
                            orderId,
                            userId,
                            line.variantId(),
                            line.quantity(),
                            "RESERVATION",
                            "Reserva de pedido online.");
                }
                history(connection, orderId, userId, null, "PENDING_PAYMENT", "Pedido criado e estoque reservado.");
                OrderDetail order = detail(connection, userId, orderId);
                connection.commit();
                return new Creation(order, false);
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public OrderDetail find(long userId, long orderId) throws SQLException {
        try (Connection connection = open()) {
            return detail(connection, userId, orderId);
        }
    }

    public OrderDetail findByKey(long userId, UUID key) throws SQLException {
        expirePending();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                lockKey(connection, userId, key);
                long id;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM public.orders WHERE user_id = ? AND idempotency_key = ?")) {
                    statement.setLong(1, userId);
                    statement.setObject(2, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        id = result.getLong(1);
                    }
                }
                OrderDetail order = detail(connection, userId, id);
                connection.commit();
                return order;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public List<OrderDetail> list(long userId) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM public.orders WHERE user_id = ? ORDER BY id DESC LIMIT 20")) {
            statement.setLong(1, userId);
            List<Long> ids = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) ids.add(result.getLong(1));
            }
            List<OrderDetail> orders = new ArrayList<>();
            for (long id : ids) orders.add(detail(connection, userId, id));
            return List.copyOf(orders);
        }
    }

    public OrderDetail cancel(long userId, long orderId) throws SQLException {
        expirePending();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                String status;
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT status FROM public.orders WHERE id = ? AND user_id = ? FOR UPDATE")) {
                    statement.setLong(1, orderId);
                    statement.setLong(2, userId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        status = result.getString(1);
                    }
                }
                if (!status.equals("CANCELLED")) {
                    if (!status.equals("PENDING_PAYMENT"))
                        throw new ApiException(
                                409, "ORDER_NOT_CANCELLABLE", "Este pedido não permite cancelamento direto.");
                    release(connection, orderId, userId, "CANCELLED", "Pedido cancelado pelo cliente.");
                }
                OrderDetail order = detail(connection, userId, orderId);
                connection.commit();
                return order;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public List<Refund> refunds(long userId, long orderId) throws SQLException {
        try (Connection connection = open()) {
            detail(connection, userId, orderId);
            return Refunds.forOrder(connection, orderId);
        }
    }

    public int expirePending() throws SQLException {
        int count = 0;
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            for (int batch = 0; batch < 100; batch++) {
                try {
                    Long id = null;
                    try (PreparedStatement statement = connection.prepareStatement(
                                    "SELECT id FROM public.orders WHERE status = 'PENDING_PAYMENT' AND reservation_expires_at <= CURRENT_TIMESTAMP ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED");
                            ResultSet result = statement.executeQuery()) {
                        if (result.next()) id = result.getLong(1);
                    }
                    if (id == null) {
                        connection.commit();
                        break;
                    }
                    release(connection, id, null, "EXPIRED", "Prazo de reserva encerrado.");
                    connection.commit();
                    count++;
                } catch (SQLException | RuntimeException exception) {
                    rollback(connection, exception);
                    throw exception;
                }
            }
        }
        return count;
    }

    static String effectiveStatus(String alias) {
        return "CASE WHEN " + alias + "status = 'PENDING_PAYMENT' AND " + alias
                + "reservation_expires_at <= CURRENT_TIMESTAMP THEN 'EXPIRED' ELSE " + alias + "status END";
    }

    void release(Connection connection, long orderId, Long userId, String status, String reason) throws SQLException {
        List<long[]> quantities = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT v.id, i.quantity FROM public.order_items i JOIN public.product_variants v ON v.id = i.product_variant_id WHERE i.order_id = ? ORDER BY v.id FOR UPDATE OF v")) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) quantities.add(new long[] {result.getLong(1), result.getInt(2)});
            }
        }
        for (long[] item : quantities) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE public.product_variants SET reserved_quantity = reserved_quantity - ? WHERE id = ? AND reserved_quantity >= ?")) {
                statement.setInt(1, (int) item[1]);
                statement.setLong(2, item[0]);
                statement.setInt(3, (int) item[1]);
                if (statement.executeUpdate() != 1) throw new SQLException("Reserva inconsistente.", "23514");
            }
            movement(connection, orderId, userId, item[0], -(int) item[1], "RESERVATION_RELEASE", reason);
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE public.orders SET status = ? WHERE id = ? AND status = 'PENDING_PAYMENT'")) {
            statement.setString(1, status);
            statement.setLong(2, orderId);
            if (statement.executeUpdate() != 1) throw new SQLException("Estado inconsistente.", "23514");
        }
        history(connection, orderId, userId, "PENDING_PAYMENT", status, reason);
    }

    static OrderDetail detail(Connection connection, long userId, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id, " + effectiveStatus("")
                        + " AS status, fulfillment_method, recipient_name, delivery_zone, delivery_address, subtotal, shipping_fee, total, created_at, reservation_expires_at FROM public.orders WHERE id = ? AND user_id = ?")) {
            statement.setLong(1, id);
            statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                List<OrderLine> lines = new ArrayList<>();
                try (PreparedStatement items = connection.prepareStatement(
                        "SELECT product_variant_id, product_name, sku, material, finish, width_cm, height_cm, measurement_reference, quantity, unit_price FROM public.order_items WHERE order_id = ? ORDER BY product_variant_id")) {
                    items.setLong(1, id);
                    try (ResultSet item = items.executeQuery()) {
                        while (item.next()) {
                            BigDecimal unitPrice = item.getBigDecimal("unit_price");
                            int quantity = item.getInt("quantity");
                            lines.add(new OrderLine(
                                    item.getLong("product_variant_id"),
                                    item.getString("product_name"),
                                    item.getString("sku"),
                                    item.getString("material"),
                                    item.getString("finish"),
                                    item.getBigDecimal("width_cm"),
                                    item.getBigDecimal("height_cm"),
                                    item.getString("measurement_reference"),
                                    quantity,
                                    unitPrice,
                                    unitPrice.multiply(BigDecimal.valueOf(quantity))));
                        }
                    }
                }
                return new OrderDetail(
                        id,
                        result.getString("status"),
                        result.getString("fulfillment_method"),
                        result.getString("recipient_name"),
                        result.getString("delivery_zone"),
                        result.getString("delivery_address"),
                        result.getBigDecimal("subtotal"),
                        result.getBigDecimal("shipping_fee"),
                        result.getBigDecimal("total"),
                        result.getObject("created_at", OffsetDateTime.class)
                                .toInstant()
                                .toString(),
                        result.getObject("reservation_expires_at", OffsetDateTime.class)
                                .toInstant()
                                .toString(),
                        lines);
            }
        }
    }

    private static void movement(
            Connection connection, long orderId, Long userId, long variantId, int delta, String type, String reason)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO public.stock_movements (product_variant_id, order_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key) VALUES (?, ?, ?, ?, 0, ?, ?, ?)")) {
            statement.setLong(1, variantId);
            statement.setLong(2, orderId);
            statement.setObject(3, userId, Types.BIGINT);
            statement.setString(4, type);
            statement.setInt(5, delta);
            statement.setString(6, reason);
            statement.setObject(7, UUID.randomUUID());
            statement.executeUpdate();
        }
    }

    static void history(Connection connection, long orderId, Long userId, String previous, String next, String reason)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO public.order_history (order_id, performed_by, previous_status, new_status, reason, operation_key) VALUES (?, ?, ?, ?, ?, ?)")) {
            statement.setLong(1, orderId);
            statement.setObject(2, userId, Types.BIGINT);
            statement.setString(3, previous);
            statement.setString(4, next);
            statement.setString(5, reason);
            statement.setObject(6, UUID.randomUUID());
            statement.executeUpdate();
        }
    }

    private static void ensurePendingLimit(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "pending-orders:" + userId);
            statement.executeQuery().close();
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT count(*) FROM public.orders WHERE user_id = ? AND status = 'PENDING_PAYMENT' AND reservation_expires_at > CURRENT_TIMESTAMP")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                if (result.getInt(1) >= MAX_PENDING_ORDERS)
                    throw new ApiException(
                            409,
                            "PENDING_ORDERS_LIMIT",
                            "Você já tem " + MAX_PENDING_ORDERS
                                    + " pedidos aguardando pagamento. Pague ou cancele um deles antes de criar outro.");
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT count(*) FROM public.orders WHERE user_id = ? AND created_at > CURRENT_TIMESTAMP - interval '1 hour'")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                if (result.getInt(1) >= MAX_ORDERS_PER_HOUR)
                    throw new ApiException(
                            429,
                            "TOO_MANY_ORDERS",
                            "Você criou muitos pedidos na última hora. Tente de novo mais tarde ou fale com a loja.");
            }
        }
    }

    private static void lockKey(Connection connection, long userId, UUID key) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, userId + ":" + key);
            statement.executeQuery().close();
        }
    }

    static void rollback(Connection connection, Exception exception) {
        try {
            connection.rollback();
        } catch (SQLException rollback) {
            exception.addSuppressed(rollback);
        }
    }

    private static ApiException notFound() {
        return new ApiException(404, "ORDER_NOT_FOUND", "Pedido não encontrado.");
    }

    private static ApiException unavailable() {
        return new ApiException(409, "ITEM_UNAVAILABLE", "Produto ou variação indisponível. Revise o carrinho.");
    }
}
