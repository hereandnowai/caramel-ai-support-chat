package ai.caramel.support.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * At most {@code limit} admitted requests per key in any rolling {@code window} (research A-11).
 * Shared by the chat limit (per user) and the auth limits (per address and per email).
 *
 * <p>Thread-safe: each key's times are updated inside {@link ConcurrentMap#compute}. Refused
 * requests are not recorded, so a client that keeps retrying does not extend its own wait. Keys
 * whose times have all left the window are removed, at most once per window, so memory stays
 * bounded by the keys active in the last window. State is per instance and in memory.
 */
public final class SlidingWindowLimiter {

    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final ConcurrentMap<String, Deque<Instant>> windows = new ConcurrentHashMap<>();
    private final AtomicReference<Instant> nextSweep;

    public SlidingWindowLimiter(int limit, Duration window, Clock clock) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        if (window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("window must be positive");
        }
        this.limit = limit;
        this.window = window;
        this.clock = clock;
        this.nextSweep = new AtomicReference<>(clock.instant().plus(window));
    }

    /**
     * Records one request for {@code key} if it is under the limit.
     *
     * @return {@code 0} when admitted, or the whole seconds (at least 1) until the oldest request
     *     in the window leaves it
     */
    public int admit(String key) {
        Instant now = clock.instant();
        sweepIfDue(now);
        int[] retryAfterSeconds = {0};
        windows.compute(key, (k, times) -> {
            Deque<Instant> recent = times == null ? new ArrayDeque<>() : times;
            dropExpired(recent, now);
            if (recent.size() >= limit) {
                long millis = Duration.between(now, recent.peekFirst().plus(window)).toMillis();
                retryAfterSeconds[0] = (int) Math.max(1L, (millis + 999L) / 1000L); // round up
            } else {
                recent.addLast(now);
            }
            return recent;
        });
        return retryAfterSeconds[0];
    }

    /** The number of keys held in memory. For tests of the memory bound. */
    int trackedKeys() {
        return windows.size();
    }

    private void dropExpired(Deque<Instant> times, Instant now) {
        Instant cutoff = now.minus(window);
        while (!times.isEmpty() && !times.peekFirst().isAfter(cutoff)) {
            times.pollFirst();
        }
    }

    /** Removes every key with no time left in the window. Runs at most once per window. */
    private void sweepIfDue(Instant now) {
        Instant due = nextSweep.get();
        if (now.isBefore(due) || !nextSweep.compareAndSet(due, now.plus(window))) {
            return;
        }
        for (String key : windows.keySet()) {
            windows.computeIfPresent(key, (k, times) -> {
                dropExpired(times, now);
                return times.isEmpty() ? null : times;
            });
        }
    }
}
