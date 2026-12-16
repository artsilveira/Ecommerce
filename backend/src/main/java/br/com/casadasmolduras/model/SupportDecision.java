package br.com.casadasmolduras.model;

import java.util.Set;

public record SupportDecision(
        String expectedStatus, String decision, String resolution, boolean refund, boolean restock) {
    public SupportDecision {
        if (!Set.of("OPEN", "UNDER_REVIEW").contains(expectedStatus == null ? "" : expectedStatus))
            throw new IllegalArgumentException("Situação inválida.");
        if (!Set.of("RESOLVED", "REJECTED").contains(decision == null ? "" : decision))
            throw new IllegalArgumentException("Decisão inválida.");
        resolution = Texts.block(resolution, 2000);
        if (decision.equals("REJECTED") && (refund || restock))
            throw new IllegalArgumentException("Recusa não gera reembolso.");
        if (restock && !refund) throw new IllegalArgumentException("Reposição exige reembolso.");
    }
}
