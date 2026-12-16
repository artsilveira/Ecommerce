package br.com.casadasmolduras.exception;

public class PasswordResetException extends RuntimeException {
    private final String code;

    public PasswordResetException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
