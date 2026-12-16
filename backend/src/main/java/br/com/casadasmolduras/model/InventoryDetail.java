package br.com.casadasmolduras.model;

import java.util.List;

public record InventoryDetail(InventoryItem item, List<Movement> history, boolean hasMoreHistory) {
    public record Movement(
            long id,
            Long orderId,
            Long performedBy,
            String actorName,
            String movementType,
            int stockDelta,
            int reservedDelta,
            String reason,
            String createdAt) {}
}
