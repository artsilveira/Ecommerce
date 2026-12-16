package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record OrderDetail(
        long id,
        String status,
        String fulfillmentMethod,
        String recipientName,
        String deliveryZone,
        String deliveryAddress,
        BigDecimal subtotal,
        BigDecimal shippingFee,
        BigDecimal total,
        String createdAt,
        String reservationExpiresAt,
        List<OrderLine> items) {
    public OrderDetail {
        items = List.copyOf(items);
    }
}
