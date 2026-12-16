package br.com.casadasmolduras.config;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record CheckoutSettings(BigDecimal centralFee, BigDecimal neighborhoodsFee) {
    public CheckoutSettings {
        centralFee = fee(centralFee);
        neighborhoodsFee = fee(neighborhoodsFee);
    }

    private static BigDecimal fee(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.compareTo(new BigDecimal("99999.99")) > 0)
            throw new IllegalArgumentException("Taxa de entrega inválida.");
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    public BigDecimal shippingFee(String method, String zone) {
        return method.equals("PICKUP")
                ? new BigDecimal("0.00")
                : zone.equals("CENTRAL") ? centralFee : neighborhoodsFee;
    }

    public static CheckoutSettings fromEnvironment() {
        return new CheckoutSettings(
                new BigDecimal(System.getenv().getOrDefault("SHIPPING_CENTRAL", "15.00")),
                new BigDecimal(System.getenv().getOrDefault("SHIPPING_NEIGHBORHOODS", "25.00")));
    }
}
