package br.com.casadasmolduras.exception;

import java.time.Duration;

public class TooManyAttemptsException extends RuntimeException {
    private final long retryAfterSeconds;

    public TooManyAttemptsException(Duration wait) {
        this(Math.max(1, (wait.toMillis() + 999) / 1000));
    }

    private TooManyAttemptsException(long seconds) {
        super("Muitas tentativas em pouco tempo. Tente novamente em " + minutes(seconds)
                + (minutes(seconds) == 1 ? " minuto." : " minutos."));
        this.retryAfterSeconds = seconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    private static long minutes(long seconds) {
        return (seconds + 59) / 60;
    }
}
