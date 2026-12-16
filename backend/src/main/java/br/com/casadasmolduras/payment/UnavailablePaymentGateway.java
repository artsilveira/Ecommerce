package br.com.casadasmolduras.payment;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.PaymentRequest;
import java.math.BigDecimal;

public final class UnavailablePaymentGateway implements PaymentGateway {
    @Override
    public Decision simulate(PaymentRequest request, BigDecimal amount) {
        throw new ApiException(
                409,
                "PAYMENT_UNAVAILABLE",
                "O pagamento de encomendas pelo site ainda não está disponível. Fale com a loja para combinar o pagamento.");
    }
}
