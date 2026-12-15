package br.com.casadasmolduras.exception;

public class EmailAlreadyRegisteredException extends RuntimeException {
    public EmailAlreadyRegisteredException() {
        super("Email já cadastrado.");
    }
}
