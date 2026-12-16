package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record ApprovalReview(
        long quoteId,
        int revisionNumber,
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
        String validUntil,
        String reviewHash) {}
