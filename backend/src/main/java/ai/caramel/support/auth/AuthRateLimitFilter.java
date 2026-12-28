package ai.caramel.support.auth;

import ai.caramel.support.config.SupportProperties;
import ai.caramel.support.web.ApiError;
import ai.caramel.support.web.ClientAddress;
import ai.caramel.support.web.SlidingWindowLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-client-address limits on sign-in and sign-up (FR-022, research A-11):
 * {@code POST /api/auth/login} at most {@code loginPerMinute} per minute and
 * {@code POST /api/auth/register} at most {@code registerPerHourPerAddress} per hour. Over the
 * limit: {@code 429}, {@code Retry-After}, and a {@code RATE_LIMITED} body. Every other path,
 * including {@code /me} and {@code /logout}, passes through.
 *
 * <p>Not a {@code @Component}: {@link SecurityConfig} adds it to the security chain before the
 * CSRF check, so the servlet container does not register it a second time. The address follows
 * the 001 rule in {@link ClientAddress}. State is per instance and in memory.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String REGISTER_PATH = "/api/auth/register";

    private final SlidingWindowLimiter loginLimiter;
    private final SlidingWindowLimiter registerLimiter;
    private final boolean trustForwardedFor;
    private final ObjectMapper objectMapper;

    public AuthRateLimitFilter(AuthProperties authProperties, SupportProperties supportProperties,
                               Clock clock, ObjectMapper objectMapper) {
        AuthProperties.RateLimit limits = authProperties.rateLimit();
        this.loginLimiter = new SlidingWindowLimiter(limits.loginPerMinute(), Duration.ofMinutes(1), clock);
        this.registerLimiter =
                new SlidingWindowLimiter(limits.registerPerHourPerAddress(), Duration.ofHours(1), clock);
        this.trustForwardedFor = supportProperties.rateLimit().trustForwardedFor();
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return limiterFor(request) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SlidingWindowLimiter limiter = limiterFor(request);
        int retryAfterSeconds = limiter.admit(ClientAddress.of(request, trustForwardedFor));
        if (retryAfterSeconds > 0) {
            response.setStatus(AuthErrorCode.RATE_LIMITED.status());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(objectMapper.writeValueAsString(
                    ApiError.rateLimited(AuthErrorCode.RATE_LIMITED, retryAfterSeconds)));
            return;
        }
        chain.doFilter(request, response);
    }

    private SlidingWindowLimiter limiterFor(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        return switch (request.getRequestURI()) {
            case LOGIN_PATH -> loginLimiter;
            case REGISTER_PATH -> registerLimiter;
            default -> null;
        };
    }
}
