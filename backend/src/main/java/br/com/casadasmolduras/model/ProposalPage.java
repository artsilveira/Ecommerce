package br.com.casadasmolduras.model;

import java.math.BigDecimal;
import java.util.List;

public record ProposalPage(
        long quoteId,
        String quoteStatus,
        int latestRevision,
        List<QuoteProposal> items,
        int page,
        int pageSize,
        boolean hasNext,
        int validityDays,
        BigDecimal depositPercentage) {}
