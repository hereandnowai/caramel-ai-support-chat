package ai.caramel.support.web;

import static org.assertj.core.api.Assertions.assertThat;

import ai.caramel.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Research A-11: one sliding-window limiter shared by the chat, sign-in, and sign-up limits. */
class SlidingWindowLimiterTest {

    private MutableClock clock;
    private SlidingWindowLimiter limiter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-11-28T10:00:00Z"));
        limiter = new SlidingWindowLimiter(3, Duration.ofMinutes(1), clock);
    }

    @Test
    void admitsUpToTheLimitThenReturnsTheSecondsToWait() {
        assertThat(limiter.admit("a")).isZero();
        assertThat(limiter.admit("a")).isZero();
        assertThat(limiter.admit("a")).isZero();

        assertThat(limiter.admit("a")).isBetween(1, 60);
    }

    @Test
    void retryTimeCountsDownToWhenTheOldestRequestLeavesTheWindow() {
        limiter.admit("a");
        clock.advance(Duration.ofSeconds(20));
        limiter.admit("a");
        limiter.admit("a");

        assertThat(limiter.admit("a")).isEqualTo(40);
    }

    @Test
    void keysAreLimitedIndependently() {
        for (int i = 0; i < 3; i++) {
            limiter.admit("a");
        }
        assertThat(limiter.admit("a")).isPositive();

        assertThat(limiter.admit("b")).isZero();
    }

    @Test
    void theWindowSlides() {
        for (int i = 0; i < 3; i++) {
            limiter.admit("a");
        }
        assertThat(limiter.admit("a")).isPositive();

        clock.advance(Duration.ofSeconds(61));

        assertThat(limiter.admit("a")).isZero();
    }

    @Test
    void aRefusedRequestDoesNotUseUpTheWindow() {
        for (int i = 0; i < 3; i++) {
            limiter.admit("a");
        }
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.admit("a")).isPositive();
        }

        clock.advance(Duration.ofSeconds(61));

        assertThat(limiter.admit("a")).isZero();
    }

    @Test
    void keysWhoseTimesHaveAllExpiredAreRemoved() {
        limiter.admit("a");
        limiter.admit("b");
        limiter.admit("c");
        assertThat(limiter.trackedKeys()).isEqualTo(3);

        clock.advance(Duration.ofSeconds(61));
        limiter.admit("c");

        assertThat(limiter.trackedKeys()).isEqualTo(1);
    }
}
