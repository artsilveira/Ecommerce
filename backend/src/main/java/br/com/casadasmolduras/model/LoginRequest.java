package br.com.casadasmolduras.model;

import java.util.Locale;

public final class LoginRequest {
    private final String email;
    private final String password;

    public LoginRequest(String email, String password) {
        if (email == null || password == null) throw new IllegalArgumentException("Credenciais obrigatórias.");
        email = email.strip().toLowerCase(Locale.ROOT);
        int length = password.codePointCount(0, password.length());
        if (email.isEmpty()
                || email.length() > 254
                || length < 1
                || length > 128
                || password.codePoints().anyMatch(c -> c >= 0xD800 && c <= 0xDFFF)) {
            throw new IllegalArgumentException("Credenciais inválidas.");
        }
        this.email = email;
        this.password = password;
    }

    public String email() {
        return email;
    }

    public String password() {
        return password;
    }
}
