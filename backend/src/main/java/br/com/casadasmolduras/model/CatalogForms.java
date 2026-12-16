package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.Set;

public final class CatalogForms {
    private CatalogForms() {}

    private static final String SLUG = "[a-z0-9]+(-[a-z0-9]+)*";
    private static final BigDecimal MAX_DIMENSION = new BigDecimal("999999.99"),
            MAX_PRICE = new BigDecimal("9999999999.99");

    public record CategoryForm(String name, String slug, boolean active) {
        public CategoryForm {
            name = Texts.line(name, 100);
            slug = slugValue(slug, 120);
        }
    }

    public record ProductForm(
            long categoryId,
            String name,
            String slug,
            String description,
            String material,
            boolean featured,
            boolean active) {
        public ProductForm {
            if (categoryId <= 0) throw new IllegalArgumentException("Categoria inválida.");
            name = Texts.line(name, 160);
            slug = slugValue(slug, 180);
            description = Texts.block(description, 5000);
            material = Texts.line(material, 120);
        }
    }

    public record VariantForm(
            BigDecimal widthCm,
            BigDecimal heightCm,
            String measurementReference,
            String finish,
            BigDecimal price,
            boolean active) {
        public VariantForm {
            widthCm = amount(widthCm, MAX_DIMENSION);
            heightCm = amount(heightCm, MAX_DIMENSION);
            price = amount(price, MAX_PRICE);
            if (!Set.of("INTERNAL", "EXTERNAL").contains(measurementReference))
                throw new IllegalArgumentException("Referência inválida.");
            finish = Texts.line(finish, 120);
        }
    }

    public record NewVariant(String sku, int initialStock, VariantForm form) {
        public NewVariant {
            if (sku == null || !(sku = sku.strip()).matches("[A-Z0-9]+(-[A-Z0-9]+)*") || sku.length() > 80)
                throw new IllegalArgumentException("SKU inválido.");
            if (initialStock < 0 || initialStock > 1000000)
                throw new IllegalArgumentException("Estoque inicial inválido.");
            if (form == null) throw new IllegalArgumentException("Variação obrigatória.");
        }
    }

    public record ImageForm(String imageUrl, String altText) {
        public ImageForm {
            if (imageUrl == null
                    || (imageUrl = imageUrl.strip()).length() > 2000
                    || !(imageUrl.matches("https://[^\\s\"'<>\\\\]+")
                            || imageUrl.matches("/[^/\\s\"'<>\\\\][^\\s\"'<>\\\\]*")))
                throw new IllegalArgumentException("Endereço de imagem inválido.");
            altText = Texts.line(altText, 250);
        }
    }

    private static String slugValue(String value, int max) {
        if (value == null || !(value = value.strip()).matches(SLUG) || value.length() > max)
            throw new IllegalArgumentException("Slug inválido.");
        return value;
    }

    private static BigDecimal amount(BigDecimal value, BigDecimal max) {
        if (value == null
                || value.signum() <= 0
                || value.compareTo(max) > 0
                || value.stripTrailingZeros().scale() > 2) throw new IllegalArgumentException("Valor inválido.");
        return value.setScale(2);
    }
}
