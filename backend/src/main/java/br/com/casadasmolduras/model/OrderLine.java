package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record OrderLine(
        long variantId,
        String productName,
        String sku,
        String material,
        String finish,
        BigDecimal widthCm,
        BigDecimal heightCm,
        String measurementReference,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal lineTotal) {}
