package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record CustomOrder(
        long id,
        long quoteId,
        int revisionNumber,
        String status,
        String productType,
        String specifications,
        String fulfillmentMethod,
        String recipientName,
        String deliveryZone,
        String deliveryAddress,
        BigDecimal productionPrice,
        int productionDays,
        BigDecimal shippingFee,
        BigDecimal total,
        BigDecimal depositPercentage,
        BigDecimal depositAmount,
        BigDecimal balanceAmount,
        String createdAt,
        String productionStartedAt,
        String expectedReadyDate,
        Customer customer,
        List<HistoryEntry> history,
        List<CustomOrderPayment> payments,
        List<String> allowedTransitions,
        List<Refund> refunds) {
    public record Customer(long id, String name, String email) {}

    public record HistoryEntry(
            String previousStatus, String newStatus, String reason, String performedBy, String createdAt) {}
}
