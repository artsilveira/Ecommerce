package br.com.casadasmolduras.payment;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface MercadoPagoApi {
    record PreferenceRequest(String reference, String title, BigDecimal amount, Instant expiresAt, String returnUrl) {}

    record Payment(
            String id,
            String status,
            String statusDetail,
            String externalReference,
            BigDecimal amount,
            String currency,
            String paymentType,
            String paymentMethod) {}

    record Refund(String id, String status) {}

    String createPreference(PreferenceRequest request) throws IOException;

    Refund refund(String paymentId, BigDecimal amount, String idempotencyKey) throws IOException;

    Refund refund(String paymentId, String refundId) throws IOException;

    Payment payment(String id) throws IOException;

    List<Payment> search(String externalReference) throws IOException;
}
