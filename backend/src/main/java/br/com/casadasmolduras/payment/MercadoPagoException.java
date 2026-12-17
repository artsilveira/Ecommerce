package br.com.casadasmolduras.payment;

import java.io.IOException;

public class MercadoPagoException extends IOException {
    private final int status;

    public MercadoPagoException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public boolean refused() {
        return status == 400 || status == 404 || status == 409 || status == 422;
    }
}
