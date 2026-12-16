package br.com.casadasmolduras.model;

import java.util.Set;

public record AdminOrderFilter(int page, String status, String fulfillmentMethod) {
    public AdminOrderFilter {
        if (page < 1
                || (status != null && !OrderTransitions.STATUSES.contains(status))
                || (fulfillmentMethod != null && !Set.of("PICKUP", "DELIVERY").contains(fulfillmentMethod)))
            throw new IllegalArgumentException("Filtro inválido.");
    }
}
