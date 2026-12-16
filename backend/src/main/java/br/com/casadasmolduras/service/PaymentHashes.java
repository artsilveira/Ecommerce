package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.PaymentRequest;

public final class PaymentHashes {
    private PaymentHashes() {}

    public static String submission(long userId, long orderId, PaymentRequest request) {
        String canonical = "simulated-payment:v1:" + userId + ":" + orderId + ":" + request.paymentMethod() + ":"
                + request.outcome();
        return RequestHash.sha256(canonical);
    }
}
