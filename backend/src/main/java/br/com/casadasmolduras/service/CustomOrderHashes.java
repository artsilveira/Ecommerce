package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.ApprovalRequest;
import br.com.casadasmolduras.model.PaymentRequest;
import java.math.BigDecimal;

public final class CustomOrderHashes {
    private record Review(
            long userId,
            long quoteId,
            long revisionId,
            ApprovalRequest request,
            String productionPrice,
            int productionDays,
            String shippingFee,
            String depositPercentage,
            String validUntil) {}

    private record Submission(long userId, long quoteId, ApprovalRequest request, String reviewHash) {}

    private CustomOrderHashes() {}

    public static String review(
            long userId,
            long quoteId,
            long revisionId,
            ApprovalRequest request,
            BigDecimal productionPrice,
            int productionDays,
            BigDecimal shippingFee,
            BigDecimal depositPercentage,
            String validUntil) {
        return RequestHash.of(new Review(
                userId,
                quoteId,
                revisionId,
                request,
                productionPrice.toPlainString(),
                productionDays,
                shippingFee.toPlainString(),
                depositPercentage.toPlainString(),
                validUntil));
    }

    public static String submission(long userId, long quoteId, ApprovalRequest request, String reviewHash) {
        return RequestHash.of(new Submission(userId, quoteId, request, reviewHash));
    }

    public static String payment(long userId, long orderId, PaymentRequest request) {
        return RequestHash.sha256("custom-order-payment:v1:" + userId + ":" + orderId + ":" + request.paymentMethod()
                + ":" + request.outcome());
    }
}
