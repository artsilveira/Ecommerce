package br.com.casadasmolduras.model;

import java.util.Set;

public record SupportRequestSubmission(Long orderId, Long customOrderId, String requestType, String description) {
    public static final Set<String> TYPES = Set.of("CANCELLATION", "DAMAGE", "EXCHANGE", "CHANGE", "OTHER");

    public SupportRequestSubmission {
        if ((orderId == null) == (customOrderId == null)
                || (orderId != null && orderId <= 0)
                || (customOrderId != null && customOrderId <= 0))
            throw new IllegalArgumentException("Informe um pedido ou uma encomenda.");
        if (!TYPES.contains(requestType == null ? "" : requestType))
            throw new IllegalArgumentException("Tipo inválido.");
        description = Texts.block(description, 2000);
    }
}
