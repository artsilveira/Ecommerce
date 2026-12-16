package br.com.casadasmolduras.payment;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class WebhookSignature {
    private WebhookSignature() {}

    public static boolean valid(String header, String requestId, String dataId, String secret) {
        if (header == null || secret == null || dataId == null) return false;
        String ts = null;
        String v1 = null;
        for (String part : header.split(",")) {
            String[] pair = part.split("=", 2);
            if (pair.length != 2) continue;
            String name = pair[0].strip();
            if (name.equals("ts")) ts = pair[1].strip();
            else if (name.equals("v1")) v1 = pair[1].strip().toLowerCase(Locale.ROOT);
        }
        if (ts == null || v1 == null || !ts.matches("[0-9]{1,20}") || !v1.matches("[0-9a-f]{64}")) return false;
        StringBuilder manifest = new StringBuilder();
        manifest.append("id:").append(dataId.toLowerCase(Locale.ROOT)).append(';');
        if (requestId != null && !requestId.isBlank())
            manifest.append("request-id:").append(requestId).append(';');
        manifest.append("ts:").append(ts).append(';');
        byte[] expected = hmac(secret, manifest.toString());
        return MessageDigest.isEqual(expected, HexFormat.of().parseHex(v1));
    }

    static byte[] hmac(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
