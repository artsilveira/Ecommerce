package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.*;

public record CounterSaleRequest(
        List<Item> items, String paymentMethod, String customerName, String notes, BigDecimal expectedTotal) {
    public static final int MAX_ITEMS = 50, MAX_QUANTITY = 1000;

    public record Item(long variantId, int quantity) {
        public Item {
            if (variantId <= 0 || quantity < 1 || quantity > MAX_QUANTITY)
                throw new IllegalArgumentException("Item inválido.");
        }
    }

    public CounterSaleRequest {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS)
            throw new IllegalArgumentException("Itens inválidos.");
        Set<Long> seen = new HashSet<>();
        for (Item item : items)
            if (item == null || !seen.add(item.variantId())) throw new IllegalArgumentException("Itens repetidos.");
        items = items.stream().sorted(Comparator.comparingLong(Item::variantId)).toList();
        if (!Set.of("CASH", "PIX", "CARD").contains(paymentMethod))
            throw new IllegalArgumentException("Forma de pagamento inválida.");
        customerName = optional(customerName, 150);
        notes = optional(notes, 500);
        if (expectedTotal == null
                || expectedTotal.signum() <= 0
                || expectedTotal.stripTrailingZeros().scale() > 2
                || expectedTotal.compareTo(new BigDecimal("9999999999.99")) > 0)
            throw new IllegalArgumentException("Total inválido.");
        expectedTotal = expectedTotal.setScale(2);
    }

    private static String optional(String value, int max) {
        return value == null || value.isBlank() ? null : Texts.line(value, max);
    }
}
