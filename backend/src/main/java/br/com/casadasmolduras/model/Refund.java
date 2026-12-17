package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record Refund(
        long id,
        Long paymentAttemptId,
        Long customOrderPaymentId,
        Long supportRequestId,
        BigDecimal amount,
        String status,
        String reason,
        String createdAt,
        String provider,
        String failureCode) {}
