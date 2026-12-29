package br.com.casadasmolduras.security;

import br.com.casadasmolduras.exception.TooManyAttemptsException;
import com.sun.net.httpserver.HttpExchange;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;

public final class AuthThrottle {
    private final AttemptLimiter loginsByAddress;
    private final AttemptLimiter loginsByEmailAndAddress;
    private final AttemptLimiter loginsByEmail;
    private final AttemptLimiter registrationsByAddress;
    private final AttemptLimiter passwordResetsByAddress;
    private final boolean trustProxy;

    public AuthThrottle(Clock clock, boolean trustProxy) {
        this.loginsByAddress = new AttemptLimiter(30, Duration.ofMinutes(15), clock);
        this.loginsByEmailAndAddress = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        this.loginsByEmail = new AttemptLimiter(100, Duration.ofMinutes(15), clock);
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

    public void loginAttempt(HttpExchange exchange, String email) {
        check(loginsByEmailAndAddress.acquire(email + " " + address(exchange)));
        check(loginsByEmail.acquire(email));
    }

    public void loginSucceeded(HttpExchange exchange, String email) {
        loginsByEmailAndAddress.clear(email + " " + address(exchange));
        loginsByEmail.clear(email);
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
                return network(hops[hops.length - 1].strip());
            }
        }
        return network(exchange.getRemoteAddress().getAddress());
    }

    static String network(String address) {
        if (!address.contains(":") || !address.matches("[0-9A-Fa-f:.]+")) return address;
        try {
            return network(InetAddress.getByName(address));
        } catch (UnknownHostException exception) {
            return address;
        }
    }

    private static String network(InetAddress address) {
        if (!(address instanceof Inet6Address)) return address.getHostAddress();
        byte[] bytes = Arrays.copyOf(address.getAddress(), 8);
        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i < 8; i += 2) prefix.append(String.format("%02x%02x:", bytes[i], bytes[i + 1]));
        return prefix.append(":/64").toString();
    }

    private static void check(Duration wait) {
        if (wait.isPositive()) throw new TooManyAttemptsException(wait);
    }
}
