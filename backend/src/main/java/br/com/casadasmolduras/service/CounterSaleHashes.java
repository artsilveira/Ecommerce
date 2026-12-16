package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.CounterSaleRequest;

public final class CounterSaleHashes {
    private CounterSaleHashes() {}

    public static String request(long actorId, CounterSaleRequest request) {
        return RequestHash.sha256("counter-sale:v1:" + actorId + ":" + RequestHash.json(request));
    }
}
