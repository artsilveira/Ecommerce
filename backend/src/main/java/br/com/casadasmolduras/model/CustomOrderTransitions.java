package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

public final class CustomOrderTransitions {
    public static final Set<String> STATUSES = Set.of(
            "AWAITING_DEPOSIT",
            "IN_PRODUCTION",
            "AWAITING_BALANCE",
            "READY_FOR_PICKUP",
            "READY_FOR_DELIVERY",
            "OUT_FOR_DELIVERY",
            "COMPLETED",
            "CANCELLED");

    private CustomOrderTransitions() {}

    public static String ready(String method) {
        return method.equals("PICKUP") ? "READY_FOR_PICKUP" : "READY_FOR_DELIVERY";
    }

    public static List<String> allowed(String current, String method, BigDecimal balance) {
        if (!Set.of("PICKUP", "DELIVERY").contains(method == null ? "" : method) || balance == null) return List.of();
        return switch (current) {
            case "AWAITING_DEPOSIT" -> List.of("CANCELLED");
            case "IN_PRODUCTION" -> List.of(balance.signum() > 0 ? "AWAITING_BALANCE" : ready(method));
            case "READY_FOR_PICKUP" -> method.equals("PICKUP") ? List.of("COMPLETED") : List.of();
            case "READY_FOR_DELIVERY" -> method.equals("DELIVERY") ? List.of("OUT_FOR_DELIVERY") : List.of();
            case "OUT_FOR_DELIVERY" -> method.equals("DELIVERY") ? List.of("COMPLETED") : List.of();
            default -> List.of();
        };
    }
}
