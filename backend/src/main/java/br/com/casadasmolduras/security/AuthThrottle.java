package br.com.casadasmolduras.security;

import br.com.casadasmolduras.exception.TooManyAttemptsException;
import com.sun.net.httpserver.HttpExchange;

import java.time.Clock;
import java.time.Duration;

public final class AuthThrottle {
    private final AttemptLimiter loginsByAddress;
    private final AttemptLimiter loginFailuresByEmail;
    private final AttemptLimiter registrationsByAddress;
    private final AttemptLimiter passwordResetsByAddress;
    private final boolean trustProxy;

    public AuthThrottle(Clock clock, boolean trustProxy) {
        this.loginsByAddress = new AttemptLimiter(30, Duration.ofMinutes(15), clock);
        this.loginFailuresByEmail = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        this.registrationsByAddress = new AttemptLimiter(10, Duration.ofHours(1), clock);
        this.passwordResetsByAddress = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        this.trustProxy = trustProxy;
    }

    public static AuthThrottle fromEnvironment(Clock clock) {
        String trustProxy = System.getenv().getOrDefault("TRUST_PROXY", "false");
        if (!trustProxy.equals("true") && !trustProxy.equals("false")) {
            throw new IllegalArgumentException("TRUST_PROXY aceita true ou false.");
        }
        return new AuthThrottle(clock, Boolean.parseBoolean(trustProxy));
    }

    public void loginAttempt(HttpExchange exchange) {
        check(loginsByAddress.acquire(address(exchange)));
    }

    public void loginAllowedFor(String email) {
        check(loginFailuresByEmail.blockedFor(email));
    }

    public void loginFailed(String email) {
        loginFailuresByEmail.record(email);
    }

    public void loginSucceeded(String email) {
        loginFailuresByEmail.clear(email);
    }

    public void registrationAttempt(HttpExchange exchange) {
        check(registrationsByAddress.acquire(address(exchange)));
    }

    public void passwordResetAttempt(HttpExchange exchange) {
        check(passwordResetsByAddress.acquire(address(exchange)));
    }

    String address(HttpExchange exchange) {
        if (trustProxy) {
            String forwarded = exchange.getRequestHeaders().getFirst("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String[] hops = forwarded.split(",");
                return hops[hops.length - 1].strip();
            }
        }
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    private static void check(Duration wait) {
        if (wait.isPositive()) throw new TooManyAttemptsException(wait);
    }
}
