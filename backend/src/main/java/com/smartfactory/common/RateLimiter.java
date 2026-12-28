/*
 * Responsibility: counts attempts per key in a fixed time window, in memory. Enough for one backend
 * instance; several instances would each count separately.
 */
package com.smartfactory.common;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

@Component
public class RateLimiter {

    /** Old windows are swept once this many keys exist, so made-up keys cannot fill the memory. */
    private static final int SWEEP_AT = 10_000;

    private record Window(Instant endsAt, int attempts) {
    }

    /** {@code firstRefusal} is true only for the attempt that crossed the limit (used to audit once). */
    public record Decision(boolean allowed, boolean firstRefusal, Duration retryAfter) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    public Decision attempt(String key, int limit, Duration per) {
        Instant now = clock.instant();
        if (windows.size() >= SWEEP_AT) {
            windows.values().removeIf(w -> !w.endsAt().isAfter(now));
        }
        Window window = windows.compute(key, (k, w) -> w == null || !w.endsAt().isAfter(now)
                ? new Window(now.plus(per), 1)
                : new Window(w.endsAt(), w.attempts() == Integer.MAX_VALUE ? w.attempts() : w.attempts() + 1));
        return new Decision(window.attempts() <= limit, window.attempts() == limit + 1,
                Duration.between(now, window.endsAt()));
    }

    public void forget(String key) {
        windows.remove(key);
    }
}
