package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record QuoteDetail(
        long id,
        String productType,
        BigDecimal widthCm,
        BigDecimal heightCm,
        String measurementReference,
        String desiredFinish,
        boolean requiresPrinting,
        String notes,
        String status,
        String cancellationReason,
        String createdAt,
        boolean requiresManualReview,
        Customer customer) {
    public record Customer(long id, String name, String email) {}

    public QuoteRequest request() {
        return new QuoteRequest(
                productType, widthCm, heightCm, measurementReference, desiredFinish, requiresPrinting, notes);
    }
}
