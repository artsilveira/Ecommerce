package br.com.casadasmolduras.model;

import java.util.Map;
import java.util.Set;

public final class SupportRules {
    public static final int EXCHANGE_DAYS = 30;
    private static final Map<String, Set<String>> ORDER = Map.of(
            "CANCELLATION", Set.of("CONFIRMED", "PREPARING", "READY_FOR_PICKUP", "READY_FOR_DELIVERY"),
            "DAMAGE", Set.of("OUT_FOR_DELIVERY", "COMPLETED"),
            "EXCHANGE", Set.of("COMPLETED"),
            "CHANGE", Set.of(),
            "OTHER",
                    Set.of(
                            "CONFIRMED",
                            "PREPARING",
                            "READY_FOR_PICKUP",
                            "READY_FOR_DELIVERY",
                            "OUT_FOR_DELIVERY",
                            "COMPLETED"));
    private static final Map<String, Set<String>> CUSTOM = Map.of(
            "CANCELLATION", Set.of("IN_PRODUCTION", "AWAITING_BALANCE", "READY_FOR_PICKUP", "READY_FOR_DELIVERY"),
            "DAMAGE", Set.of("OUT_FOR_DELIVERY", "COMPLETED"),
            "EXCHANGE", Set.of(),
            "CHANGE", Set.of("IN_PRODUCTION", "AWAITING_BALANCE"),
            "OTHER",
                    Set.of(
                            "AWAITING_DEPOSIT",
                            "IN_PRODUCTION",
                            "AWAITING_BALANCE",
                            "READY_FOR_PICKUP",
                            "READY_FOR_DELIVERY",
                            "OUT_FOR_DELIVERY",
                            "COMPLETED"));

    private SupportRules() {}

    public static String orderRefusal(String type, String status) {
        if (ORDER.get(type).contains(status)) return null;
        if (status.equals("PENDING_PAYMENT"))
            return type.equals("CANCELLATION")
                    ? "Pedidos aguardando pagamento podem ser cancelados diretamente na página do pedido."
                    : "O pedido ainda não foi pago.";
        if (Set.of("CANCELLED", "EXPIRED").contains(status))
            return "Este pedido foi encerrado e não aceita novas solicitações.";
        return switch (type) {
            case "CANCELLATION" -> "Pedidos em entrega ou concluídos não podem ser cancelados. Use avaria ou troca.";
            case "DAMAGE" -> "A avaria pode ser informada depois que o pedido sair para entrega ou for concluído.";
            case "EXCHANGE" -> "A troca pode ser solicitada depois que o pedido for concluído.";
            case "CHANGE" -> "Alterações de especificação se aplicam somente a encomendas.";
            default -> "Este pedido não aceita solicitações nesta situação.";
        };
    }

    public static String customOrderRefusal(String type, String status) {
        if (CUSTOM.get(type).contains(status)) return null;
        if (status.equals("CANCELLED")) return "Esta encomenda foi cancelada e não aceita novas solicitações.";
        if (status.equals("AWAITING_DEPOSIT") && type.equals("CANCELLATION"))
            return "Antes do pagamento do sinal, a encomenda pode ser cancelada diretamente na página da encomenda.";
        return switch (type) {
            case "CANCELLATION" -> "Encomendas em entrega ou concluídas não podem ser canceladas. Use avaria.";
            case "DAMAGE" -> "A avaria pode ser informada depois que a encomenda sair para entrega ou for concluída.";
            case "EXCHANGE" -> "Peças sob medida não têm troca sem avaria. Informe uma avaria ou outro assunto.";
            case "CHANGE" ->
                "Alterações podem ser solicitadas enquanto a encomenda está em produção ou aguardando saldo.";
            default -> "Esta encomenda não aceita solicitações nesta situação.";
        };
    }
}
