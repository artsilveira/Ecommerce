package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.CounterSaleRequest;
import com.google.gson.Gson;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class CounterSaleHashes {
    private static final Gson JSON = new Gson();

    private CounterSaleHashes() {}

    public static String request(long actorId, CounterSaleRequest request) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(("counter-sale:v1:" + actorId + ":" + JSON.toJson(request))
                                    .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
