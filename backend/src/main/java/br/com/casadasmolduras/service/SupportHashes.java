package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.OrderCancellationRequest;
import br.com.casadasmolduras.model.SupportDecision;
import br.com.casadasmolduras.model.SupportRequestSubmission;
import com.google.gson.Gson;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class SupportHashes {
    private static final Gson JSON = new Gson();

    private SupportHashes() {}

    public static String submission(long userId, SupportRequestSubmission request) {
        return digest("support-request:v1:" + userId + ":" + JSON.toJson(request));
    }

    public static String decision(long actorId, long requestId, SupportDecision decision) {
        return digest("support-decision:v1:" + actorId + ":" + requestId + ":" + JSON.toJson(decision));
    }

    public static String cancellation(long actorId, long orderId, OrderCancellationRequest request) {
        return digest("order-cancellation:v1:" + actorId + ":" + orderId + ":" + JSON.toJson(request));
    }

    private static String digest(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
