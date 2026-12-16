package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.CheckoutRequest;
import br.com.casadasmolduras.model.OrderLine;
import com.google.gson.Gson;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

public final class CheckoutHashes {
    private static final Gson JSON = new Gson();

    private record Review(long userId, CheckoutRequest request, List<OrderLine> lines, BigDecimal shippingFee) {}

    private record Submission(long userId, CheckoutRequest request, String reviewHash) {}

    public static String review(long userId, CheckoutRequest request, List<OrderLine> lines, BigDecimal shippingFee) {
        return digest(new Review(userId, request, lines, shippingFee));
    }

    public static String submission(long userId, CheckoutRequest request, String reviewHash) {
        return digest(new Submission(userId, request, reviewHash));
    }

    private static String digest(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(JSON.toJson(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
