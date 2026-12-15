package br.com.casadasmolduras.model;

import java.util.Set;

public record PaymentRequest(String paymentMethod, String outcome) {
    public PaymentRequest {
        if (!Set.of("PIX", "CARD").contains(paymentMethod == null ? "" : paymentMethod)
                || !Set.of("APPROVED", "DECLINED").contains(outcome == null ? "" : outcome)) {
            throw new IllegalArgumentException("Método ou resultado da simulação inválido.");
        }
    }
}
