package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record AdminOrderPage(List<Summary> items, int page, int pageSize, boolean hasNext) {
    public record Summary(
            long id,
            String status,
            String fulfillmentMethod,
            String recipientName,
            String customerName,
            String customerEmail,
            BigDecimal total,
            String createdAt) {}

    public AdminOrderPage {
        items = List.copyOf(items);
    }
}
