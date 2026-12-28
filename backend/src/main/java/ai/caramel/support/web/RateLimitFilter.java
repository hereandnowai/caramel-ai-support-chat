package ai.caramel.support.web;

import ai.caramel.support.chat.ChatFailure;
import ai.caramel.support.config.SupportProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-user limit on {@code POST /api/chat} (spec FR-021, research A-11): at most
 * {@code support.rate-limit.per-minute} messages in any rolling minute for each signed-in user,
 * whatever address they send from. Over the limit, the client gets HTTP 429 with
 * {@code Retry-After} and a {@code RATE_LIMITED} body.
 *
 * <p>The user ID is read from the plain servlet {@link Principal}, which the security request
 * wrapper provides, so this package needs no security import. This filter runs after the
 * security chain; a request with no principal has already been answered with {@code 401} there,
 * so it is passed through untouched. {@code DELETE} is not limited, so a customer can always
 * start a new chat. State is per instance and in memory, which matches the MVP scope.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final String CHAT_PATH = "/api/chat";

    private final SlidingWindowLimiter limiter;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(SupportProperties properties, Clock clock, ObjectMapper objectMapper) {
        this.limiter = new SlidingWindowLimiter(properties.rateLimit().perMinute(), WINDOW, clock);
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !("POST".equalsIgnoreCase(request.getMethod()) && CHAT_PATH.equals(request.getRequestURI()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Principal user = request.getUserPrincipal();
        if (user == null) {
            chain.doFilter(request, response);
            return;
        }
        int retryAfterSeconds = limiter.admit(user.getName());
        if (retryAfterSeconds > 0) {
            reject(response, retryAfterSeconds);
            return;
        }
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, int retryAfterSeconds) throws IOException {
        ChatFailure failure = ChatFailure.rateLimited(retryAfterSeconds);
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(ApiError.from(failure)));
    }
}
