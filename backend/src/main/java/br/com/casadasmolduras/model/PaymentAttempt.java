package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record PaymentAttempt(
        long id,
        long orderId,
        String paymentMethod,
        String status,
        BigDecimal amount,
        String failureCode,
        String createdAt,
        String provider) {}
