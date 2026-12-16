package br.com.casadasmolduras.model;

public record StockAdjustmentRequest(int stockDelta, String reason) {
    public StockAdjustmentRequest {
        if (stockDelta == 0 || stockDelta < -1_000_000 || stockDelta > 1_000_000)
            throw new IllegalArgumentException("Quantidade de ajuste inválida.");
        if (reason == null) throw new IllegalArgumentException("Motivo obrigatório.");
        reason = reason.strip();
        if (reason.isEmpty()
                || reason.length() > 500
                || reason.codePoints().anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF)))
            throw new IllegalArgumentException("Motivo de 1 a 500 caracteres válidos.");
    }
}
