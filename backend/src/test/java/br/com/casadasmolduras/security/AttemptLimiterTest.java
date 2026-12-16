package br.com.casadasmolduras.security;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class AttemptLimiterTest {
    @Test
    void acquireCountsEachAttemptAndReopensAfterTheWindow() {
        var clock = new MutableClock();
        var limiter = new AttemptLimiter(2, Duration.ofMinutes(10), clock);
        assertEquals(Duration.ZERO, limiter.acquire("a"));
        assertEquals(Duration.ZERO, limiter.acquire("a"));
        clock.now = clock.now.plus(Duration.ofMinutes(4));
        assertEquals(Duration.ofMinutes(6), limiter.acquire("a"));
        assertEquals(Duration.ZERO, limiter.acquire("b"));
        clock.now = clock.now.plus(Duration.ofMinutes(6));
        assertEquals(Duration.ZERO, limiter.acquire("a"));
    }

    @Test
    void recordedFailuresBlockOnlyAfterTheLimitAndClearResets() {
        var clock = new MutableClock();
        var limiter = new AttemptLimiter(3, Duration.ofMinutes(15), clock);
        for (int failure = 0; failure < 3; failure++) {
            assertEquals(Duration.ZERO, limiter.blockedFor("cliente@exemplo.test"));
            limiter.record("cliente@exemplo.test");
        }
        assertEquals(Duration.ofMinutes(15), limiter.blockedFor("cliente@exemplo.test"));
        limiter.clear("cliente@exemplo.test");
        assertEquals(Duration.ZERO, limiter.blockedFor("cliente@exemplo.test"));
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThrows(
                IllegalArgumentException.class, () -> new AttemptLimiter(0, Duration.ofMinutes(1), Clock.systemUTC()));
        assertThrows(IllegalArgumentException.class, () -> new AttemptLimiter(1, Duration.ZERO, Clock.systemUTC()));
    }

    private static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-16T12:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
