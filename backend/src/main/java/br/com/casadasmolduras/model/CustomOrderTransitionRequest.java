package br.com.casadasmolduras.model;

public record CustomOrderTransitionRequest(String expectedStatus, String newStatus, String reason) {
    public CustomOrderTransitionRequest {
        if (!CustomOrderTransitions.STATUSES.contains(expectedStatus == null ? "" : expectedStatus)
                || !CustomOrderTransitions.STATUSES.contains(newStatus == null ? "" : newStatus)
                || expectedStatus.equals(newStatus)) throw new IllegalArgumentException("Estados inválidos.");
        if (reason == null) throw new IllegalArgumentException("Motivo obrigatório.");
        reason = reason.strip();
        if (reason.isEmpty()
                || reason.length() > 500
                || reason.codePoints().anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF)))
            throw new IllegalArgumentException("Informe motivo de 1 a 500 caracteres válidos.");
    }
}
