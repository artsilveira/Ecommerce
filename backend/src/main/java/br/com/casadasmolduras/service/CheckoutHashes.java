package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.CheckoutRequest;
import br.com.casadasmolduras.model.OrderLine;
import java.math.BigDecimal;
import java.util.List;

public final class CheckoutHashes {
    private record Review(long userId, CheckoutRequest request, List<OrderLine> lines, BigDecimal shippingFee) {}

    private record Submission(long userId, CheckoutRequest request, String reviewHash) {}

    public static String review(long userId, CheckoutRequest request, List<OrderLine> lines, BigDecimal shippingFee) {
        return RequestHash.of(new Review(userId, request, lines, shippingFee));
    }

    public static String submission(long userId, CheckoutRequest request, String reviewHash) {
        return RequestHash.of(new Submission(userId, request, reviewHash));
    }
}
