package br.com.casadasmolduras.service;

import com.google.gson.Gson;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class RequestHash {
    private static final Gson JSON = new Gson();

    private RequestHash() {}

    public static String of(Object value) {
        return sha256(json(value));
    }

    public static String json(Object value) {
        return JSON.toJson(value);
    }

    public static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
