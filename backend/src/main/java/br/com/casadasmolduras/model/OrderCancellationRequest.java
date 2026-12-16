package br.com.casadasmolduras.model;

public record OrderCancellationRequest(String expectedStatus, String reason) {
    public OrderCancellationRequest {
        if (!OrderTransitions.STATUSES.contains(expectedStatus == null ? "" : expectedStatus))
            throw new IllegalArgumentException("Estado inválido.");
        reason = Texts.line(reason, 500);
    }
}
