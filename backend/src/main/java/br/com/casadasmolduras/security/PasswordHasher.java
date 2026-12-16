package br.com.casadasmolduras.security;

import br.com.casadasmolduras.exception.ServerBusyException;
import com.password4j.Argon2Function;
import com.password4j.Password;
import com.password4j.types.Argon2;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public class PasswordHasher {
    private static final Argon2Function FUNCTION = Argon2Function.getInstance(19456, 2, 1, 32, Argon2.ID);
    private final Semaphore permits;
    private final Duration wait;

    public PasswordHasher() {
        this(8, Duration.ofSeconds(5));
    }

    public PasswordHasher(int concurrency, Duration wait) {
        if (concurrency < 1 || wait == null || wait.isNegative())
            throw new IllegalArgumentException("Limite de hashing inválido.");
        this.permits = new Semaphore(concurrency);
        this.wait = wait;
    }

    public String hash(String password) {
        return limited(
                () -> Password.hash(password).addRandomSalt(16).with(FUNCTION).getResult());
    }

    public boolean verify(String password, String encodedHash) {
        return limited(() -> Password.check(password, encodedHash).with(FUNCTION));
    }

    private <T> T limited(Supplier<T> task) {
        try {
            if (!permits.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS)) throw new ServerBusyException();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ServerBusyException();
        }
        try {
            return task.get();
        } finally {
            permits.release();
        }
    }
}
