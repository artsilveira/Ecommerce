package br.com.casadasmolduras.model;

import java.math.BigDecimal;

public record CustomOrderPayment(
        long id,
        long customOrderId,
        String installment,
        String paymentMethod,
        String status,
        BigDecimal amount,
        String failureCode,
        String createdAt,
        String provider) {}
