package br.com.casadasmolduras.config;

import java.math.BigDecimal;

public record ProposalSettings(int validityDays, BigDecimal depositPercentage) {
    public ProposalSettings {
        if (validityDays < 1
                || validityDays > 30
                || depositPercentage == null
                || depositPercentage.signum() <= 0
                || depositPercentage.compareTo(new BigDecimal("100")) > 0)
            throw new IllegalArgumentException("Configuração de proposta inválida.");
        depositPercentage = depositPercentage.setScale(2, java.math.RoundingMode.UNNECESSARY);
    }

    public static ProposalSettings fromEnvironment() {
        return new ProposalSettings(
                Integer.parseInt(System.getenv().getOrDefault("QUOTE_VALIDITY_DAYS", "7")),
                new BigDecimal(System.getenv().getOrDefault("QUOTE_DEPOSIT_PERCENTAGE", "50.00")));
    }
}
