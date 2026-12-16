package br.com.casadasmolduras.exception;

public class ForbiddenRequestException extends RuntimeException {
    public ForbiddenRequestException() {
        super("Requisição não permitida.");
    }
}
