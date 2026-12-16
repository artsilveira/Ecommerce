package br.com.casadasmolduras.security;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class CommonPasswords {
    public static final String MESSAGE =
            "Essa senha é comum ou fácil de adivinhar. Use uma frase com palavras que só você associaria.";
    private static final Set<String> KNOWN = load();

    private CommonPasswords() {}

    public static boolean weak(String password, String... personal) {
        String normalized = password.strip().toLowerCase(Locale.ROOT);
        if (KNOWN.contains(normalized)) return true;
        if (normalized.codePoints().distinct().count() < 5) return true;
        String compact = normalized.replaceAll("[^\\p{L}\\p{N}]", "");
        if (compact.contains("casadasmolduras")) return true;
        if (repeated(compact) || sequential(compact)) return true;
        for (String value : personal) {
            if (value == null) continue;
            String part = value.toLowerCase(Locale.ROOT).split("@", 2)[0].replaceAll("[^\\p{L}\\p{N}]", "");
            if (part.length() >= 4 && compact.length() - part.length() < 6 && compact.contains(part)) return true;
        }
        return false;
    }

    private static boolean repeated(String value) {
        int length = value.length();
        for (int size = 1; size <= length / 2; size++) {
            if (length % size == 0
                    && value.substring(0, size).repeat(length / size).equals(value)) return true;
        }
        return false;
    }

    private static boolean sequential(String value) {
        int breaks = 0;
        for (int i = 1; i < value.length(); i++) {
            if (Math.abs(value.charAt(i) - value.charAt(i - 1)) > 1) breaks++;
        }
        return breaks <= 2;
    }

    private static Set<String> load() {
        Set<String> passwords = new HashSet<>();
        try (InputStream input = CommonPasswords.class.getResourceAsStream("/senhas-comuns.txt")) {
            if (input == null) throw new IllegalStateException("Lista de senhas comuns ausente.");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) if (!line.isEmpty()) passwords.add(line);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return Set.copyOf(passwords);
    }
}
