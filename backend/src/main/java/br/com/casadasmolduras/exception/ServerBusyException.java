package br.com.casadasmolduras.exception;

public class ServerBusyException extends RuntimeException {
    public ServerBusyException() {
        super("Muitos acessos ao mesmo tempo. Tente novamente em alguns segundos.");
    }
}
