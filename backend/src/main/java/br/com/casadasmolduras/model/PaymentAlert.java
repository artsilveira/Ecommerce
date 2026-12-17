package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record PaymentAlert(
        long id,
        String kind,
        String providerPaymentId,
        Long orderId,
        Long customOrderId,
        Long refundId,
        BigDecimal amount,
        String detail,
        String createdAt,
        String resolvedAt,
        String resolvedBy,
        String resolution) {}
