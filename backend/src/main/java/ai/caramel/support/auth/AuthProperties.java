package ai.caramel.support.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Account and session settings under {@code support.auth} (research A-7, A-11, A-12). The idle
 * limit is the container's {@code server.servlet.session.timeout}; the absolute limit since
 * sign-in is here, because the container does not track it.
 */
@ConfigurationProperties("support.auth")
public record AuthProperties(
        @DefaultValue Session session,
        @DefaultValue RateLimit rateLimit,
        @DefaultValue Throttle throttle) {

    /** Session lifetime: the most time a session may live after sign-in, however active. */
    public record Session(@DefaultValue("7d") Duration absoluteTimeout) {}

    /**
     * Sign-in and sign-up limits (FR-022, research A-11). Sign-in and sign-up are counted per
     * client address; sign-up is also counted per normalized email address.
     */
    public record RateLimit(
            @DefaultValue("10") int loginPerMinute,
            @DefaultValue("5") int registerPerHourPerAddress,
            @DefaultValue("5") int registerPerHourPerEmail) {}

    /**
     * Brute-force protection per email (FR-023, research A-12): after {@code maxFailures} failed
     * sign-ins within {@code failureWindow}, a delay of {@code initialDelay} that doubles with each
     * further failure, up to {@code maxDelay}.
     */
    public record Throttle(
            @DefaultValue("5") int maxFailures,
            @DefaultValue("15m") Duration failureWindow,
            @DefaultValue("30s") Duration initialDelay,
            @DefaultValue("15m") Duration maxDelay) {}

    /** The defaults, for tests and slices that do not bind properties. */
    public static AuthProperties defaults() {
        return new AuthProperties(
                new Session(Duration.ofDays(7)),
                new RateLimit(10, 5, 5),
                new Throttle(5, Duration.ofMinutes(15), Duration.ofSeconds(30), Duration.ofMinutes(15)));
    }
}
