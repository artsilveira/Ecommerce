package br.com.casadasmolduras.model;

import java.util.List;
import java.util.Set;

public final class OrderTransitions {
    public static final Set<String> STATUSES = Set.of(
            "PENDING_PAYMENT",
            "CONFIRMED",
            "PREPARING",
            "READY_FOR_PICKUP",
            "READY_FOR_DELIVERY",
            "OUT_FOR_DELIVERY",
            "COMPLETED",
            "CANCELLED",
            "EXPIRED");

    private OrderTransitions() {}

    public static List<String> allowed(String current, String method) {
        if (!Set.of("PICKUP", "DELIVERY").contains(method == null ? "" : method)) return List.of();
        return switch (current) {
            case "CONFIRMED" -> List.of("PREPARING");
            case "PREPARING" -> List.of(method.equals("PICKUP") ? "READY_FOR_PICKUP" : "READY_FOR_DELIVERY");
            case "READY_FOR_PICKUP" -> method.equals("PICKUP") ? List.of("COMPLETED") : List.of();
            case "READY_FOR_DELIVERY" -> method.equals("DELIVERY") ? List.of("OUT_FOR_DELIVERY") : List.of();
            case "OUT_FOR_DELIVERY" -> method.equals("DELIVERY") ? List.of("COMPLETED") : List.of();
            default -> List.of();
        };
    }
}
