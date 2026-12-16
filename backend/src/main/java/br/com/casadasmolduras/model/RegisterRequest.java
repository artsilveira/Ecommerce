package br.com.casadasmolduras.model;

import java.util.Locale;
import java.util.regex.Pattern;

public final class RegisterRequest {
    private static final Pattern EMAIL = Pattern.compile(
            "^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+$");

    private final String name;
    private final String email;
    private final String password;

    public RegisterRequest(String name, String email, String password) {
        if (name == null || email == null || password == null) {
            throw new IllegalArgumentException("Nome, email e senha são obrigatórios.");
        }
        name = name.strip();
        email = email.strip().toLowerCase(Locale.ROOT);
        if (name.isEmpty() || name.length() > 150 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Nome deve conter de 1 a 150 caracteres, sem controles.");
        }
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw new IllegalArgumentException("Email inválido.");
        }
        String localPart = email.substring(0, email.indexOf('@'));
        if (localPart.length() > 64
                || localPart.startsWith(".")
                || localPart.endsWith(".")
                || localPart.contains("..")) {
            throw new IllegalArgumentException("Email inválido.");
        }
        if (!validPassword(password) || hasUnpairedSurrogate(name)) {
            throw new IllegalArgumentException("Senha deve conter de 15 a 128 caracteres válidos.");
        }
        this.name = name;
        this.email = email;
        this.password = password;
    }

    public String name() {
        return name;
    }

    public String email() {
        return email;
    }

    public String password() {
        return password;
    }

    public static boolean validPassword(String password) {
        if (password == null) return false;
        int length = password.codePointCount(0, password.length());
        return length >= 15 && length <= 128 && !password.isBlank() && !hasUnpairedSurrogate(password);
    }

    private static boolean hasUnpairedSurrogate(String value) {
        return value.codePoints().anyMatch(codePoint -> codePoint >= 0xD800 && codePoint <= 0xDFFF);
    }
}
