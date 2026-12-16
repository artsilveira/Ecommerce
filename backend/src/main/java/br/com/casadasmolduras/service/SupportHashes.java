package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.OrderCancellationRequest;
import br.com.casadasmolduras.model.SupportDecision;
import br.com.casadasmolduras.model.SupportRequestSubmission;

public final class SupportHashes {
    private SupportHashes() {}

    public static String submission(long userId, SupportRequestSubmission request) {
        return RequestHash.sha256("support-request:v1:" + userId + ":" + RequestHash.json(request));
    }

    public static String decision(long actorId, long requestId, SupportDecision decision) {
        return RequestHash.sha256(
                "support-decision:v1:" + actorId + ":" + requestId + ":" + RequestHash.json(decision));
    }

    public static String cancellation(long actorId, long orderId, OrderCancellationRequest request) {
        return RequestHash.sha256("order-cancellation:v1:" + actorId + ":" + orderId + ":" + RequestHash.json(request));
    }
}
