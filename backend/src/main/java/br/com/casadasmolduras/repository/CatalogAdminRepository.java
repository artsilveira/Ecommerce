package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.AdminCatalog.*;
import br.com.casadasmolduras.model.CatalogForms.*;
import br.com.casadasmolduras.model.ProductImage;
import java.sql.*;
import java.util.*;

public class CatalogAdminRepository {
    public static final int PAGE_SIZE = 20, MAX_IMAGES = 12;

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T transaction(Work<T> work, String uniqueCode, String uniqueMessage) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                if (exception instanceof SQLException sql && "23505".equals(sql.getSQLState()) && uniqueCode != null)
                    throw new CheckoutException(409, uniqueCode, uniqueMessage);
                if (exception instanceof SQLException sql && "23503".equals(sql.getSQLState()))
                    throw categoryNotFound();
                throw exception;
            }
        }
    }

    public List<CategoryItem> categories() throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement("""
            SELECT c.id, c.name, c.slug, c.is_active, (SELECT count(*) FROM public.products p WHERE p.category_id = c.id) AS products
            FROM public.categories c ORDER BY c.id
            """);
                ResultSet result = statement.executeQuery()) {
            List<CategoryItem> items = new ArrayList<>();
            while (result.next()) items.add(category(result));
            return items;
        }
    }

    public CategoryItem createCategory(CategoryForm form) throws SQLException {
        return transaction(
                connection -> {
                    long id;
                    try (PreparedStatement statement = connection.prepareStatement(
                            "INSERT INTO public.categories (name, slug, is_active) VALUES (?, ?, ?) RETURNING id")) {
                        statement.setString(1, form.name());
                        statement.setString(2, form.slug());
                        statement.setBoolean(3, form.active());
                        try (ResultSet result = statement.executeQuery()) {
                            result.next();
                            id = result.getLong(1);
                        }
                    }
                    return category(connection, id);
                },
                "CATEGORY_SLUG_IN_USE",
                "Já existe uma categoria com este endereço.");
    }

    public CategoryItem updateCategory(long id, CategoryForm form) throws SQLException {
        return transaction(
                connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE public.categories SET name = ?, slug = ?, is_active = ? WHERE id = ?")) {
                        statement.setString(1, form.name());
                        statement.setString(2, form.slug());
                        statement.setBoolean(3, form.active());
                        statement.setLong(4, id);
                        if (statement.executeUpdate() != 1) throw categoryNotFound();
                    }
                    return category(connection, id);
                },
                "CATEGORY_SLUG_IN_USE",
                "Já existe uma categoria com este endereço.");
    }

    public ProductList products(Filter filter) throws SQLException {
        String sql = """
            SELECT p.id, p.name, p.slug, p.category_id, c.name AS category_name, c.is_active AS category_active, p.is_active, p.is_featured,
                   count(v.id) AS variants, count(v.id) FILTER (WHERE v.is_active) AS active_variants,
                   min(v.price) FILTER (WHERE v.is_active) AS starting_price,
                   (SELECT count(*) FROM public.product_images i WHERE i.product_id = p.id) AS images
            FROM public.products p
            JOIN public.categories c ON c.id = p.category_id
            LEFT JOIN public.product_variants v ON v.product_id = p.id
            WHERE 1=1"""
                + (filter.q() == null
                        ? ""
                        : " AND (POSITION(LOWER(?) IN LOWER(p.name)) > 0 OR EXISTS (SELECT 1 FROM public.product_variants s WHERE s.product_id = p.id AND POSITION(LOWER(?) IN LOWER(s.sku)) > 0))")
                + (filter.categoryId() == null ? "" : " AND p.category_id = ?")
                + (filter.active() == null ? "" : " AND p.is_active = ?")
                + " GROUP BY p.id, c.id ORDER BY p.id DESC LIMIT " + (PAGE_SIZE + 1) + " OFFSET ?";
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            if (filter.q() != null) {
                statement.setString(parameter++, filter.q());
                statement.setString(parameter++, filter.q());
            }
            if (filter.categoryId() != null) statement.setLong(parameter++, filter.categoryId());
            if (filter.active() != null) statement.setBoolean(parameter++, filter.active());
            statement.setLong(parameter, (long) (filter.page() - 1) * PAGE_SIZE);
            List<ProductItem> items = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    items.add(new ProductItem(
                            result.getLong("id"),
                            result.getString("name"),
                            result.getString("slug"),
                            result.getLong("category_id"),
                            result.getString("category_name"),
                            result.getBoolean("category_active"),
                            result.getBoolean("is_active"),
                            result.getBoolean("is_featured"),
                            result.getInt("variants"),
                            result.getInt("active_variants"),
                            result.getBigDecimal("starting_price"),
                            result.getInt("images")));
            }
            boolean more = items.size() > PAGE_SIZE;
            if (more) items.removeLast();
            return new ProductList(items, filter.page(), PAGE_SIZE, more);
        }
    }

    public Product product(long id) throws SQLException {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                Product product = product(connection, id);
                connection.commit();
                return product;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Product createProduct(ProductForm form) throws SQLException {
        if (form.active()) throw withoutVariant();
        return transaction(
                connection -> {
                    requireCategory(connection, form.categoryId());
                    long id;
                    try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO public.products (category_id, name, slug, description, material, is_featured, is_active)
                VALUES (?, ?, ?, ?, ?, ?, false) RETURNING id
                """)) {
                        productFields(statement, form);
                        try (ResultSet result = statement.executeQuery()) {
                            result.next();
                            id = result.getLong(1);
                        }
                    }
                    return product(connection, id);
                },
                "PRODUCT_SLUG_IN_USE",
                "Já existe um produto com este endereço.");
    }

    public Product updateProduct(long id, ProductForm form) throws SQLException {
        return transaction(
                connection -> {
                    lockProduct(connection, id);
                    requireCategory(connection, form.categoryId());
                    if (form.active() && activeVariants(connection, id) == 0) throw withoutVariant();
                    try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE public.products SET category_id = ?, name = ?, slug = ?, description = ?, material = ?, is_featured = ?, is_active = ?
                WHERE id = ?
                """)) {
                        productFields(statement, form);
                        statement.setBoolean(7, form.active());
                        statement.setLong(8, id);
                        statement.executeUpdate();
                    }
                    return product(connection, id);
                },
                "PRODUCT_SLUG_IN_USE",
                "Já existe um produto com este endereço.");
    }

    public Result createVariant(long actorId, long productId, UUID key, NewVariant request) throws SQLException {
        return transaction(
                connection -> {
                    try (PreparedStatement statement =
                            connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
                        statement.setString(1, "catalog-variant:" + key);
                        statement.executeQuery().close();
                    }
                    try (PreparedStatement statement = connection.prepareStatement("""
                SELECT m.movement_type, m.performed_by, m.order_id, m.stock_delta, v.product_id, v.sku
                FROM public.stock_movements m JOIN public.product_variants v ON v.id = m.product_variant_id
                WHERE m.operation_key = ?
                """)) {
                        statement.setObject(1, key);
                        try (ResultSet result = statement.executeQuery()) {
                            if (result.next()) {
                                if (!result.getString("movement_type").equals("INITIAL_STOCK")
                                        || result.getObject("order_id") != null
                                        || !Objects.equals(result.getObject("performed_by", Long.class), actorId)
                                        || result.getLong("product_id") != productId
                                        || !result.getString("sku").equals(request.sku())
                                        || result.getInt("stock_delta") != request.initialStock())
                                    throw new CheckoutException(
                                            409,
                                            "VARIANT_IDEMPOTENCY_CONFLICT",
                                            "Esta confirmação já está associada a outra variação.");
                                lockProduct(connection, productId);
                                return new Result(product(connection, productId), true);
                            }
                        }
                    }
                    lockProduct(connection, productId);
                    long variantId;
                    VariantForm form = request.form();
                    try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO public.product_variants (product_id, sku, width_cm, height_cm, measurement_reference, finish, price, is_active)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """)) {
                        statement.setLong(1, productId);
                        statement.setString(2, request.sku());
                        statement.setBigDecimal(3, form.widthCm());
                        statement.setBigDecimal(4, form.heightCm());
                        statement.setString(5, form.measurementReference());
                        statement.setString(6, form.finish());
                        statement.setBigDecimal(7, form.price());
                        statement.setBoolean(8, form.active());
                        try (ResultSet result = statement.executeQuery()) {
                            result.next();
                            variantId = result.getLong(1);
                        }
                    }
                    if (request.initialStock() > 0) {
                        try (PreparedStatement statement = connection.prepareStatement(
                                "UPDATE public.product_variants SET stock_quantity = ? WHERE id = ?")) {
                            statement.setInt(1, request.initialStock());
                            statement.setLong(2, variantId);
                            statement.executeUpdate();
                        }
                        try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.stock_movements (product_variant_id, performed_by, movement_type, stock_delta, reserved_delta, reason, operation_key)
                    VALUES (?, ?, 'INITIAL_STOCK', ?, 0, 'Estoque inicial informado no cadastro da variação.', ?)
                    """)) {
                            statement.setLong(1, variantId);
                            statement.setLong(2, actorId);
                            statement.setInt(3, request.initialStock());
                            statement.setObject(4, key);
                            statement.executeUpdate();
                        }
                    }
                    return new Result(product(connection, productId), false);
                },
                "SKU_IN_USE",
                "Já existe uma variação com este SKU.");
    }

    public Product updateVariant(long variantId, VariantForm form) throws SQLException {
        return transaction(
                connection -> {
                    long productId = productOfVariant(connection, variantId);
                    boolean productActive = lockProduct(connection, productId);
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT is_active FROM public.product_variants WHERE id = ? FOR UPDATE")) {
                        statement.setLong(1, variantId);
                        try (ResultSet result = statement.executeQuery()) {
                            if (!result.next()) throw variantNotFound();
                            if (result.getBoolean(1)
                                    && !form.active()
                                    && productActive
                                    && activeVariants(connection, productId) == 1)
                                throw new CheckoutException(
                                        409,
                                        "LAST_ACTIVE_VARIANT",
                                        "Este produto está à venda e precisa de ao menos uma variação ativa. Desative o produto antes.");
                        }
                    }
                    try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE public.product_variants SET width_cm = ?, height_cm = ?, measurement_reference = ?, finish = ?, price = ?, is_active = ?
                WHERE id = ?
                """)) {
                        statement.setBigDecimal(1, form.widthCm());
                        statement.setBigDecimal(2, form.heightCm());
                        statement.setString(3, form.measurementReference());
                        statement.setString(4, form.finish());
                        statement.setBigDecimal(5, form.price());
                        statement.setBoolean(6, form.active());
                        statement.setLong(7, variantId);
                        statement.executeUpdate();
                    }
                    return product(connection, productId);
                },
                null,
                null);
    }

    public Product addImage(long productId, ImageForm form) throws SQLException {
        return transaction(
                connection -> {
                    lockProduct(connection, productId);
                    int count, next;
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT count(*), COALESCE(max(display_order) + 1, 0) FROM public.product_images WHERE product_id = ?")) {
                        statement.setLong(1, productId);
                        try (ResultSet result = statement.executeQuery()) {
                            result.next();
                            count = result.getInt(1);
                            next = result.getInt(2);
                        }
                    }
                    if (count >= MAX_IMAGES)
                        throw new CheckoutException(
                                409, "IMAGE_LIMIT", "Cada produto aceita até " + MAX_IMAGES + " imagens.");
                    try (PreparedStatement statement = connection.prepareStatement(
                            "INSERT INTO public.product_images (product_id, image_url, alt_text, display_order) VALUES (?, ?, ?, ?)")) {
                        statement.setLong(1, productId);
                        statement.setString(2, form.imageUrl());
                        statement.setString(3, form.altText());
                        statement.setInt(4, next);
                        statement.executeUpdate();
                    }
                    return product(connection, productId);
                },
                null,
                null);
    }

    public Product moveImage(long imageId, boolean up) throws SQLException {
        return transaction(
                connection -> {
                    long productId = productOfImage(connection, imageId);
                    lockProduct(connection, productId);
                    List<long[]> images = new ArrayList<>();
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT id, display_order FROM public.product_images WHERE product_id = ? ORDER BY display_order, id FOR UPDATE")) {
                        statement.setLong(1, productId);
                        try (ResultSet result = statement.executeQuery()) {
                            while (result.next()) images.add(new long[] {result.getLong(1), result.getInt(2)});
                        }
                    }
                    int index = -1;
                    for (int i = 0; i < images.size(); i++) if (images.get(i)[0] == imageId) index = i;
                    if (index < 0) throw imageNotFound();
                    int other = up ? index - 1 : index + 1;
                    if (other < 0 || other >= images.size()) return product(connection, productId);
                    long[] current = images.get(index), neighbor = images.get(other);
                    long temporary =
                            images.stream().mapToLong(image -> image[1]).max().orElse(0) + 1;
                    setOrder(connection, current[0], temporary);
                    setOrder(connection, neighbor[0], current[1]);
                    setOrder(connection, current[0], neighbor[1]);
                    return product(connection, productId);
                },
                null,
                null);
    }

    public Product deleteImage(long imageId) throws SQLException {
        return transaction(
                connection -> {
                    long productId = productOfImage(connection, imageId);
                    lockProduct(connection, productId);
                    try (PreparedStatement statement =
                            connection.prepareStatement("DELETE FROM public.product_images WHERE id = ?")) {
                        statement.setLong(1, imageId);
                        if (statement.executeUpdate() != 1) throw imageNotFound();
                    }
                    return product(connection, productId);
                },
                null,
                null);
    }

    private static void setOrder(Connection connection, long imageId, long order) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("UPDATE public.product_images SET display_order = ? WHERE id = ?")) {
            statement.setInt(1, Math.toIntExact(order));
            statement.setLong(2, imageId);
            statement.executeUpdate();
        }
    }

    private static void productFields(PreparedStatement statement, ProductForm form) throws SQLException {
        statement.setLong(1, form.categoryId());
        statement.setString(2, form.name());
        statement.setString(3, form.slug());
        statement.setString(4, form.description());
        statement.setString(5, form.material());
        statement.setBoolean(6, form.featured());
    }

    private static void requireCategory(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT 1 FROM public.categories WHERE id = ?")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw categoryNotFound();
            }
        }
    }

    private static boolean lockProduct(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT is_active FROM public.products WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw productNotFound();
                return result.getBoolean(1);
            }
        }
    }

    private static int activeVariants(Connection connection, long productId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT count(*) FROM public.product_variants WHERE product_id = ? AND is_active")) {
            statement.setLong(1, productId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private static long productOfVariant(Connection connection, long variantId) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT product_id FROM public.product_variants WHERE id = ?")) {
            statement.setLong(1, variantId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw variantNotFound();
                return result.getLong(1);
            }
        }
    }

    private static long productOfImage(Connection connection, long imageId) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT product_id FROM public.product_images WHERE id = ?")) {
            statement.setLong(1, imageId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw imageNotFound();
                return result.getLong(1);
            }
        }
    }

    private static CategoryItem category(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT c.id, c.name, c.slug, c.is_active, (SELECT count(*) FROM public.products p WHERE p.category_id = c.id) AS products
            FROM public.categories c WHERE c.id = ?
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw categoryNotFound();
                return category(result);
            }
        }
    }

    private static CategoryItem category(ResultSet result) throws SQLException {
        return new CategoryItem(
                result.getLong("id"),
                result.getString("name"),
                result.getString("slug"),
                result.getBoolean("is_active"),
                result.getInt("products"));
    }

    private static Product product(Connection connection, long id) throws SQLException {
        Product base;
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT p.id, p.category_id, c.name AS category_name, c.is_active AS category_active, p.name, p.slug, p.description, p.material, p.is_featured, p.is_active
            FROM public.products p JOIN public.categories c ON c.id = p.category_id WHERE p.id = ?
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw productNotFound();
                base = new Product(
                        result.getLong("id"),
                        result.getLong("category_id"),
                        result.getString("category_name"),
                        result.getBoolean("category_active"),
                        result.getString("name"),
                        result.getString("slug"),
                        result.getString("description"),
                        result.getString("material"),
                        result.getBoolean("is_featured"),
                        result.getBoolean("is_active"),
                        List.of(),
                        List.of());
            }
        }
        List<Variant> variants = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT id, sku, width_cm, height_cm, measurement_reference, finish, price, stock_quantity, reserved_quantity, is_active
            FROM public.product_variants WHERE product_id = ? ORDER BY id
            """)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    int stock = result.getInt("stock_quantity"), reserved = result.getInt("reserved_quantity");
                    variants.add(new Variant(
                            result.getLong("id"),
                            result.getString("sku"),
                            result.getBigDecimal("width_cm"),
                            result.getBigDecimal("height_cm"),
                            result.getString("measurement_reference"),
                            result.getString("finish"),
                            result.getBigDecimal("price"),
                            stock,
                            reserved,
                            stock - reserved,
                            result.getBoolean("is_active")));
                }
            }
        }
        List<ProductImage> images = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id, image_url, alt_text, display_order FROM public.product_images WHERE product_id = ? ORDER BY display_order, id")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    images.add(new ProductImage(
                            result.getLong("id"),
                            result.getString("image_url"),
                            result.getString("alt_text"),
                            result.getInt("display_order")));
            }
        }
        return new Product(
                base.id(),
                base.categoryId(),
                base.categoryName(),
                base.categoryActive(),
                base.name(),
                base.slug(),
                base.description(),
                base.material(),
                base.featured(),
                base.active(),
                List.copyOf(variants),
                List.copyOf(images));
    }

    private static CheckoutException withoutVariant() {
        return new CheckoutException(
                409,
                "PRODUCT_WITHOUT_ACTIVE_VARIANT",
                "Cadastre e ative ao menos uma variação antes de colocar o produto à venda.");
    }

    private static CheckoutException categoryNotFound() {
        return new CheckoutException(404, "CATEGORY_NOT_FOUND", "Categoria não encontrada.");
    }

    private static CheckoutException productNotFound() {
        return new CheckoutException(404, "PRODUCT_NOT_FOUND", "Produto não encontrado.");
    }

    private static CheckoutException variantNotFound() {
        return new CheckoutException(404, "VARIANT_NOT_FOUND", "Variação não encontrada.");
    }

    private static CheckoutException imageNotFound() {
        return new CheckoutException(404, "IMAGE_NOT_FOUND", "Imagem não encontrada.");
    }
}
