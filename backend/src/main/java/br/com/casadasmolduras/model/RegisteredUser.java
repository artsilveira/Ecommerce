package br.com.casadasmolduras.model;

import br.com.casadasmolduras.exception.ApiException;

public record RegisteredUser(long id, String name, String email, String role, boolean emailVerified) {
    public RegisteredUser(long id, String name, String email, String role) {
        this(id, name, email, role, true);
    }

    public void requireVerifiedEmail() {
        if (!emailVerified)
            throw new ApiException(
                    403,
                    "EMAIL_NOT_VERIFIED",
                    "Confirme seu email antes de continuar. Use o link que enviamos para " + email + ".");
    }
}
