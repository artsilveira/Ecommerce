package br.com.casadasmolduras.model;

import java.math.*;
import java.util.List;

public record ProposalRequest(
        int expectedRevision, String specifications, List<Component> components, int productionDays) {
    public record Component(String description, BigDecimal amount) {
        public Component {
            description = text(description, 120, false);
            if (amount == null || amount.signum() < 0 || amount.compareTo(new BigDecimal("9999999999.99")) > 0)
                throw new IllegalArgumentException("Custo inválido.");
            try {
                amount = amount.setScale(2, RoundingMode.UNNECESSARY);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("Use até duas casas decimais.");
            }
        }
    }

    public ProposalRequest {
        if (expectedRevision < 0 || expectedRevision == Integer.MAX_VALUE || productionDays < 1 || productionDays > 365)
            throw new IllegalArgumentException("Versão ou prazo inválido.");
        specifications = text(specifications, 4000, true);
        if (components == null || components.isEmpty() || components.size() > 20)
            throw new IllegalArgumentException("Informe de 1 a 20 componentes.");
        components = List.copyOf(components);
        BigDecimal total = components.stream().map(Component::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0 || total.compareTo(new BigDecimal("9999999999.99")) > 0)
            throw new IllegalArgumentException("Preço total inválido.");
    }

    public BigDecimal productionPrice() {
        return components.stream().map(Component::amount).reduce(new BigDecimal("0.00"), BigDecimal::add);
    }

    private static String text(String value, int limit, boolean multiline) {
        if (value == null) throw new IllegalArgumentException("Texto obrigatório.");
        value = value.replace("\r\n", "\n").strip();
        if (value.isEmpty()
                || value.length() > limit
                || value.codePoints()
                        .anyMatch(c -> (Character.isISOControl(c) && !(multiline && c == '\n'))
                                || (c >= 0xD800 && c <= 0xDFFF))) throw new IllegalArgumentException("Texto inválido.");
        return value;
    }
}
