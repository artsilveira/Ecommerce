package br.com.casadasmolduras.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

public final class AttemptLimiter {
    private static final int MAX_KEYS = 100_000;

    private record Window(Instant start, int count) {}

    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private volatile Instant lastPurge = Instant.MIN;

    public AttemptLimiter(int limit, Duration window, Clock clock) {
        if (limit < 1 || window == null || window.isNegative() || window.isZero() || clock == null) {
            throw new IllegalArgumentException("Limite inválido.");
        }
        this.limit = limit;
        this.window = window;
        this.clock = clock;
    }

    public Duration acquire(String key) {
        Instant now = clock.instant();
        if (full(key, now)) return window;
        Duration[] wait = {Duration.ZERO};
        windows.compute(key, (ignored, current) -> {
            if (current == null || expired(current, now)) return new Window(now, 1);
            if (current.count() >= limit) {
                wait[0] = Duration.between(now, current.start().plus(window));
                return current;
            }
            return new Window(current.start(), current.count() + 1);
        });
        return wait[0];
    }

    public void clear(String key) {
        windows.remove(key);
    }

    private boolean full(String key, Instant now) {
        if (windows.size() < MAX_KEYS || windows.containsKey(key)) return false;
        if (now.isAfter(lastPurge.plusSeconds(60))) {
            lastPurge = now;
            windows.values().removeIf(current -> expired(current, now));
        }
        return windows.size() >= MAX_KEYS;
    }

    private boolean expired(Window current, Instant now) {
        return !now.isBefore(current.start().plus(window));
    }
}
