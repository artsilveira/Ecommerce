package br.com.casadasmolduras.model;

public record PasswordResetConfirmation(String token, String password) {
    public PasswordResetConfirmation {
        if (token == null || password == null) throw new IllegalArgumentException("Token e senha são obrigatórios.");
    }
}
