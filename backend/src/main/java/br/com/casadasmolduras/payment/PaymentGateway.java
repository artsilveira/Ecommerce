package br.com.casadasmolduras.payment;

import br.com.casadasmolduras.model.PaymentRequest;
import java.math.BigDecimal;

public interface PaymentGateway {
    record Decision(String status, String failureCode) {
        public Decision {
            if (!("APPROVED".equals(status) && failureCode == null)
                    && !("DECLINED".equals(status)
                            && failureCode != null
                            && !failureCode.isBlank()
                            && failureCode.length() <= 50)) {
                throw new IllegalArgumentException("Resultado de pagamento inválido.");
            }
        }
    }

    Decision simulate(PaymentRequest request, BigDecimal amount);
}
