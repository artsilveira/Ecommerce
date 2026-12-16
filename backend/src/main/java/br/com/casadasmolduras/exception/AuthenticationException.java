package br.com.casadasmolduras.exception;

public class AuthenticationException extends RuntimeException {
    public AuthenticationException() {
        super("Autenticação necessária ou credenciais inválidas.");
    }
}
