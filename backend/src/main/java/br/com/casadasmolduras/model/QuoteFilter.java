package br.com.casadasmolduras.model;

import java.util.Set;

public record QuoteFilter(int page, String status) {
    public static final Set<String> STATUSES =
            Set.of("RECEIVED", "UNDER_REVIEW", "RESPONDED", "APPROVED", "EXPIRED", "CANCELLED");

    public QuoteFilter {
        if (page < 1 || (status != null && !STATUSES.contains(status)))
            throw new IllegalArgumentException("Filtro inválido.");
    }
}
