package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record SupportRequest(
        long id,
        Long orderId,
        Long customOrderId,
        String requestType,
        String description,
        String status,
        String resolution,
        String resolvedBy,
        String resolvedAt,
        String createdAt,
        Target target,
        Customer customer,
        List<Refund> refunds) {
    public record Target(
            String status, String fulfillmentMethod, BigDecimal total, BigDecimal paid, BigDecimal refunded) {}

    public record Customer(long id, String name, String email) {}

    public SupportRequest {
        refunds = List.copyOf(refunds);
    }
}
