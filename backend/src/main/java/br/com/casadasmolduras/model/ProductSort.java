package br.com.casadasmolduras.model;

public enum ProductSort {
    ID,
    PRICE_ASC,
    PRICE_DESC;

    public static ProductSort fromParameter(String value) {
        return switch (value) {
            case "id" -> ID;
            case "price_asc" -> PRICE_ASC;
            case "price_desc" -> PRICE_DESC;
            default -> throw new IllegalArgumentException("Ordenação inválida.");
        };
    }
}
