package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.PaymentRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class PaymentHashes {
    private PaymentHashes() {}

    public static String submission(long userId, long orderId, PaymentRequest request) {
        String canonical = "simulated-payment:v1:" + userId + ":" + orderId + ":" + request.paymentMethod() + ":"
                + request.outcome();
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
