package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

public record QuoteRequest(
        String productType,
        BigDecimal widthCm,
        BigDecimal heightCm,
        String measurementReference,
        String desiredFinish,
        boolean requiresPrinting,
        String notes) {
    public QuoteRequest {
        if (!Set.of("FRAME", "ARTWORK", "MIRROR").contains(productType == null ? "" : productType)
                || !Set.of("INTERNAL", "EXTERNAL").contains(measurementReference == null ? "" : measurementReference))
            throw new IllegalArgumentException("Tipo ou referência de medida inválido.");
        widthCm = dimension(widthCm);
        heightCm = dimension(heightCm);
        desiredFinish = text(desiredFinish, 120);
        notes = text(notes, 2000);
        if (productType.equals("MIRROR") && requiresPrinting)
            throw new IllegalArgumentException("Espelho não admite impressão.");
    }

    private static BigDecimal dimension(BigDecimal value) {
        if (value == null || value.signum() <= 0 || value.compareTo(new BigDecimal("999999.99")) > 0)
            throw new IllegalArgumentException("Medida inválida.");
        try {
            return value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Use até duas casas decimais.");
        }
    }

    private static String text(String value, int limit) {
        if (value == null) throw new IllegalArgumentException("Texto obrigatório.");
        value = value.strip();
        if (value.isEmpty()
                || value.length() > limit
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF)))
            throw new IllegalArgumentException("Texto inválido.");
        return value;
    }

    public boolean requiresManualReview() {
        return widthCm.compareTo(BigDecimal.TEN) < 0
                || widthCm.compareTo(new BigDecimal("100")) > 0
                || heightCm.compareTo(BigDecimal.TEN) < 0
                || heightCm.compareTo(new BigDecimal("100")) > 0;
    }
}
