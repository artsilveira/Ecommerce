package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.ApprovalRequest;
import com.google.gson.Gson;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class CustomOrderHashes {
    private static final Gson JSON = new Gson();
    private record Review(long userId, long quoteId, long revisionId, ApprovalRequest request, String productionPrice, int productionDays,
                          String shippingFee, String depositPercentage, String validUntil) { }
    private record Submission(long userId, long quoteId, ApprovalRequest request, String reviewHash) { }
    private CustomOrderHashes() { }
    public static String review(long userId, long quoteId, long revisionId, ApprovalRequest request, BigDecimal productionPrice, int productionDays,
                                BigDecimal shippingFee, BigDecimal depositPercentage, String validUntil) {
        return digest(new Review(userId, quoteId, revisionId, request, productionPrice.toPlainString(), productionDays, shippingFee.toPlainString(), depositPercentage.toPlainString(), validUntil));
    }
    public static String submission(long userId, long quoteId, ApprovalRequest request, String reviewHash) { return digest(new Submission(userId, quoteId, request, reviewHash)); }
    private static String digest(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.toJson(value).getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
}
