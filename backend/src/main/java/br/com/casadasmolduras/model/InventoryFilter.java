package br.com.casadasmolduras.model;

public record InventoryFilter(int page, String q, boolean lowStock) {
    public InventoryFilter {
        if (page < 1) throw new IllegalArgumentException("Página inválida.");
        if (q != null) {
            q = q.strip();
            if (q.isEmpty()
                    || q.length() > 160
                    || q.codePoints().anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF)))
                throw new IllegalArgumentException("Busca inválida.");
        }
    }
}
