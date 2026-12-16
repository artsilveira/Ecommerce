package br.com.casadasmolduras.model;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public record CheckoutRequest(
        List<Item> items, String fulfillmentMethod, String recipientName, String deliveryZone, String deliveryAddress) {
    public record Item(long variantId, int quantity) {
        public Item {
            if (variantId < 1 || quantity < 1 || quantity > 99) throw new IllegalArgumentException("Item inválido.");
        }
    }

    public CheckoutRequest {
        if (items == null
                || items.isEmpty()
                || items.size() > 100
                || items.stream().anyMatch(item -> item == null))
            throw new IllegalArgumentException("Informe de 1 a 100 variações.");
        Set<Long> unique = new HashSet<>();
        for (Item item : items)
            if (!unique.add(item.variantId())) throw new IllegalArgumentException("Variação repetida.");
        items = items.stream().sorted(Comparator.comparingLong(Item::variantId)).toList();
        recipientName = text(recipientName, 150, false);
        if (!Set.of("PICKUP", "DELIVERY").contains(fulfillmentMethod == null ? "" : fulfillmentMethod))
            throw new IllegalArgumentException("Modalidade inválida.");
        if (fulfillmentMethod.equals("PICKUP")) {
            if (deliveryZone != null || deliveryAddress != null)
                throw new IllegalArgumentException("Retirada não exige endereço ou zona.");
        } else {
            if (!Set.of("CENTRAL", "NEIGHBORHOODS").contains(deliveryZone == null ? "" : deliveryZone))
                throw new IllegalArgumentException("Entrega disponível apenas nas zonas Centro e Bairros.");
            deliveryAddress = text(deliveryAddress, 1000, true);
        }
    }

    private static String text(String value, int max, boolean multiline) {
        if (value == null) throw new IllegalArgumentException("Campo obrigatório.");
        value = value.strip();
        if (value.isEmpty()
                || value.length() > max
                || value.codePoints()
                        .anyMatch(c -> (Character.isISOControl(c) && !(multiline && c == '\n'))
                                || (c >= 0xD800 && c <= 0xDFFF))) throw new IllegalArgumentException("Texto inválido.");
        return value;
    }
}
