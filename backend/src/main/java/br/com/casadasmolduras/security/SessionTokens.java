package br.com.casadasmolduras.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class SessionTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private SessionTokens() {}

    public static String create() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    public static boolean isValid(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{43}");
    }

    public static String hash(String token) {
        if (!isValid(token)) throw new IllegalArgumentException("Token inválido.");
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("SHA-256 indisponível.", exception);
        }
    }

    public static String csrfToken(String sessionToken) {
        if (!isValid(sessionToken)) throw new IllegalArgumentException("Token inválido.");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(sessionToken.getBytes(StandardCharsets.US_ASCII), "HmacSHA256"));
            return ENCODER.encodeToString(mac.doFinal("casadasmolduras:csrf:v1".getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC indisponível.", exception);
        }
    }

    public static boolean validCsrf(String sessionToken, String csrfToken) {
        return isValid(sessionToken)
                && isValid(csrfToken)
                && MessageDigest.isEqual(
                        csrfToken(sessionToken).getBytes(StandardCharsets.US_ASCII),
                        csrfToken.getBytes(StandardCharsets.US_ASCII));
    }
}
