package br.com.casadasmolduras.payment;

import br.com.casadasmolduras.model.PaymentRequest;
import java.math.BigDecimal;

public final class SimulatedPaymentGateway implements PaymentGateway {
    @Override
    public Decision simulate(PaymentRequest request, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("Valor inválido.");
        return request.outcome().equals("APPROVED")
                ? new Decision("APPROVED", null)
                : new Decision("DECLINED", "SIMULATED_DECLINE");
    }
}
