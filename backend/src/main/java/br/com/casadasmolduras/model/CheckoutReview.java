package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record CheckoutReview(
        List<OrderLine> items,
        String fulfillmentMethod,
        String recipientName,
        String deliveryZone,
        String deliveryAddress,
        BigDecimal subtotal,
        BigDecimal shippingFee,
        BigDecimal total,
        String reviewHash) {
    public CheckoutReview {
        items = List.copyOf(items);
    }
}
