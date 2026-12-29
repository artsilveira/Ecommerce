package br.com.casadasmolduras.security;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class Totp {
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long STEP_SECONDS = 30;

    private Totp() {}

    public static String newSecret() {
        byte[] bytes = new byte[20];
        RANDOM.nextBytes(bytes);
        return encode(bytes);
    }

    public static boolean validSecret(String secret) {
        return secret != null && secret.matches("[A-Z2-7]{32}");
    }

    public static boolean validCode(String code) {
        return code != null && code.matches("[0-9]{6}");
    }

    public static long step(Instant now) {
        return Math.floorDiv(now.getEpochSecond(), STEP_SECONDS);
    }

    public static OptionalLong matchingStep(String secret, String code, Instant now) {
        if (!validSecret(secret) || !validCode(code)) return OptionalLong.empty();
        long current = step(now);
        for (long step = current - 1; step <= current + 1; step++)
            if (constantEquals(code(secret, step), code)) return OptionalLong.of(step);
        return OptionalLong.empty();
    }

    public static String code(String secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(decode(secret), "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            return String.format("%06d", binary % 1_000_000);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HmacSHA1 indisponível.", exception);
        }
    }

    public static String uri(String secret, String account) {
        String issuer = "Casa das Molduras";
        return "otpauth://totp/" + encodeUri(issuer + ":" + account) + "?secret=" + secret + "&issuer="
                + encodeUri(issuer) + "&algorithm=SHA1&digits=6&period=30";
    }

    private static String encodeUri(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static boolean constantEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
    }

    static String encode(byte[] bytes) {
        var output = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte value : bytes) {
            buffer = (buffer << 8) | (value & 0xff);
            bits += 8;
            while (bits >= 5) {
                output.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) output.append(ALPHABET.charAt((buffer << (5 - bits)) & 31));
        return output.toString();
    }

    static byte[] decode(String text) {
        var output = new ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char character : text.toCharArray()) {
            int value = ALPHABET.indexOf(character);
            if (value < 0) throw new IllegalArgumentException("Segredo inválido.");
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                output.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return output.toByteArray();
    }
}
