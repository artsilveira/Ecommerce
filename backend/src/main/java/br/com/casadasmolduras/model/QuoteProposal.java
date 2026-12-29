package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record QuoteProposal(
        long id,
        int revisionNumber,
        long createdBy,
        String actorName,
        String specifications,
        List<ProposalRequest.Component> components,
        String legacyCostBreakdown,
        BigDecimal productionPrice,
        int productionDays,
        BigDecimal depositPercentage,
        String createdAt,
        String validUntil,
        boolean expired) {
    public QuoteProposal forCustomer() {
        return new QuoteProposal(
                id,
                revisionNumber,
                0,
                null,
                specifications,
                components,
                legacyCostBreakdown,
                productionPrice,
                productionDays,
                depositPercentage,
                createdAt,
                validUntil,
                expired);
    }
}
