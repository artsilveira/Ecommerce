package br.com.casadasmolduras.model;

import java.util.Set;

public record ApprovalRequest(
        int revisionNumber,
        String fulfillmentMethod,
        String recipientName,
        String deliveryZone,
        String deliveryAddress) {
    public ApprovalRequest {
        if (revisionNumber < 1) throw new IllegalArgumentException("Versão inválida.");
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
        value = value.replace("\r\n", "\n").strip();
        if (value.isEmpty()
                || value.length() > max
                || value.codePoints()
                        .anyMatch(c -> (Character.isISOControl(c) && !(multiline && c == '\n'))
                                || (c >= 0xD800 && c <= 0xDFFF))) throw new IllegalArgumentException("Texto inválido.");
        return value;
    }
}
