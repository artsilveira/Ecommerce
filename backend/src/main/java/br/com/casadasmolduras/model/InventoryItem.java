package br.com.casadasmolduras.model;

public record InventoryItem(
        long variantId,
        long productId,
        String productName,
        String sku,
        String finish,
        java.math.BigDecimal price,
        boolean productActive,
        boolean variantActive,
        boolean categoryActive,
        int stockQuantity,
        int reservedQuantity,
        int availableQuantity,
        boolean lowStock) {}
