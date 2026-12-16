package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record ProductFilter(
        int page,
        String categorySlug,
        String searchTerm,
        ProductSort sort,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        BigDecimal widthCm,
        BigDecimal heightCm,
        String finish) {
    private static final BigDecimal MAX_PRICE = new BigDecimal("9999999999.99");

    public ProductFilter(
            int page,
            String categorySlug,
            String searchTerm,
            ProductSort sort,
            BigDecimal minPrice,
            BigDecimal maxPrice) {
        this(page, categorySlug, searchTerm, sort, minPrice, maxPrice, null, null, null);
    }

    public ProductFilter {
        if (page < 1) {
            throw new IllegalArgumentException("A página deve ser maior que zero.");
        }
        if (sort == null) {
            throw new IllegalArgumentException("Ordenação obrigatória.");
        }
        if (categorySlug != null
                && (categorySlug.length() > 120 || !categorySlug.matches("[a-z0-9]+(?:-[a-z0-9]+)*"))) {
            throw new IllegalArgumentException("Slug de categoria inválido.");
        }
        if (searchTerm != null) {
            searchTerm = searchTerm.strip();
            if (searchTerm.isEmpty() || searchTerm.length() > 160) {
                throw new IllegalArgumentException("Busca deve conter entre 1 e 160 caracteres.");
            }
        }

        widthCm = validateDimension(widthCm);
        heightCm = validateDimension(heightCm);
        if (finish != null) {
            finish = finish.strip();
            if (finish.isEmpty() || finish.length() > 120) {
                throw new IllegalArgumentException("Acabamento deve conter entre 1 e 120 caracteres.");
            }
        }

        minPrice = validatePrice(minPrice);
        maxPrice = validatePrice(maxPrice);
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new IllegalArgumentException("Preço mínimo não pode superar o máximo.");
        }
    }

    private static BigDecimal validateDimension(BigDecimal value) {
        if (value == null) return null;
        if (value.signum() <= 0 || value.scale() > 2 || value.compareTo(new BigDecimal("999999.99")) > 0) {
            throw new IllegalArgumentException("Medida deve ser positiva e ter até duas casas decimais.");
        }
        return value.setScale(2);
    }

    private static BigDecimal validatePrice(BigDecimal value) {
        if (value == null) return null;
        if (value.signum() < 0 || value.scale() > 2 || value.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("Preço fora do intervalo ou precisão permitidos.");
        }
        return value.setScale(2);
    }
}
