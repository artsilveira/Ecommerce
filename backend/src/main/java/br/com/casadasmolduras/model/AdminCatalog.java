package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public final class AdminCatalog {
    private AdminCatalog() {}

    public record CategoryItem(long id, String name, String slug, boolean active, int productCount) {}

    public record ProductItem(
            long id,
            String name,
            String slug,
            long categoryId,
            String categoryName,
            boolean categoryActive,
            boolean active,
            boolean featured,
            int variantCount,
            int activeVariantCount,
            BigDecimal startingPrice,
            int imageCount) {}

    public record ProductList(List<ProductItem> items, int page, int pageSize, boolean hasNext) {}

    public record Variant(
            long id,
            String sku,
            BigDecimal widthCm,
            BigDecimal heightCm,
            String measurementReference,
            String finish,
            BigDecimal price,
            int stockQuantity,
            int reservedQuantity,
            int availableQuantity,
            boolean active) {}

    public record Product(
            long id,
            long categoryId,
            String categoryName,
            boolean categoryActive,
            String name,
            String slug,
            String description,
            String material,
            boolean featured,
            boolean active,
            List<Variant> variants,
            List<ProductImage> images) {}

    public record Filter(int page, String q, Long categoryId, Boolean active) {}

    public record Result(Product product, boolean replayed) {}
}
