package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record CounterSale(
        long id,
        long performedBy,
        String performerName,
        String customerName,
        String paymentMethod,
        BigDecimal total,
        String notes,
        String createdAt,
        List<Line> items) {
    public record Line(
            long variantId,
            String productName,
            String sku,
            String finish,
            BigDecimal widthCm,
            BigDecimal heightCm,
            String measurementReference,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            int availableNow,
            boolean lowStock) {}

    public record Summary(
            long id,
            String createdAt,
            String performerName,
            String customerName,
            String paymentMethod,
            BigDecimal total,
            int itemCount,
            int unitCount) {}

    public record Page(List<Summary> items, int page, int pageSize, boolean hasNext) {}
}
