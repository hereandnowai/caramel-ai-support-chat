package ai.caramel.support.auth;

import static org.assertj.core.api.Assertions.assertThat;

import ai.caramel.support.MutableClock;
import ai.caramel.support.TestSettings;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * FR-022, research A-11: per-address limits on sign-in (10 per minute) and sign-up (5 per hour).
 * Over the limit: {@code 429}, {@code Retry-After}, and code {@code RATE_LIMITED}.
 */
class AuthRateLimitFilterTest {

    private MutableClock clock;
    private AuthRateLimitFilter filter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-11-28T10:00:00Z"));
        filter = new AuthRateLimitFilter(AuthProperties.defaults(), TestSettings.defaults(), clock,
                new ObjectMapper());
    }

    @Test
    void tenSignInsPerMinutePassAndTheEleventhIsRefused() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(send("POST", "/api/auth/login", "10.0.0.1").getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse refused = send("POST", "/api/auth/login", "10.0.0.1");

        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(Integer.parseInt(refused.getHeader("Retry-After"))).isBetween(1, 60);
        assertThat(refused.getContentType()).startsWith("application/json");
        assertThat(refused.getContentAsString())
                .contains("\"code\":\"RATE_LIMITED\"")
                .contains("\"retryAfterSeconds\":" + refused.getHeader("Retry-After"));
    }

    @Test
    void fiveSignUpsPerHourPassAndTheSixthIsRefused() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(send("POST", "/api/auth/register", "10.0.0.2").getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse refused = send("POST", "/api/auth/register", "10.0.0.2");

        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(Integer.parseInt(refused.getHeader("Retry-After"))).isBetween(1, 3600);
        assertThat(refused.getContentAsString()).contains("RATE_LIMITED");
    }

    @Test
    void anotherAddressIsNotAffected() throws Exception {
        for (int i = 0; i < 10; i++) {
            send("POST", "/api/auth/login", "10.0.0.3");
        }
        for (int i = 0; i < 5; i++) {
            send("POST", "/api/auth/register", "10.0.0.3");
        }
        assertThat(send("POST", "/api/auth/login", "10.0.0.3").getStatus()).isEqualTo(429);
        assertThat(send("POST", "/api/auth/register", "10.0.0.3").getStatus()).isEqualTo(429);

        assertThat(send("POST", "/api/auth/login", "10.0.0.4").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/auth/register", "10.0.0.4").getStatus()).isEqualTo(200);
    }

    @Test
    void signInAndSignUpLimitsAreCountedSeparately() throws Exception {
        for (int i = 0; i < 5; i++) {
            send("POST", "/api/auth/register", "10.0.0.5");
        }

        for (int i = 0; i < 10; i++) {
            assertThat(send("POST", "/api/auth/login", "10.0.0.5").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void meAndLogoutAreNeverLimited() throws Exception {
        for (int i = 0; i < 30; i++) {
            assertThat(send("GET", "/api/auth/me", "10.0.0.6").getStatus()).isEqualTo(200);
            assertThat(send("POST", "/api/auth/logout", "10.0.0.6").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void theSignInWindowSlidesAfterOneMinute() throws Exception {
        for (int i = 0; i < 10; i++) {
            send("POST", "/api/auth/login", "10.0.0.7");
        }
        assertThat(send("POST", "/api/auth/login", "10.0.0.7").getStatus()).isEqualTo(429);

        clock.advance(Duration.ofSeconds(61));

        assertThat(send("POST", "/api/auth/login", "10.0.0.7").getStatus()).isEqualTo(200);
    }

    @Test
    void theSignUpWindowSlidesAfterOneHour() throws Exception {
        for (int i = 0; i < 5; i++) {
            send("POST", "/api/auth/register", "10.0.0.8");
        }
        clock.advance(Duration.ofMinutes(59));
        assertThat(send("POST", "/api/auth/register", "10.0.0.8").getStatus()).isEqualTo(429);

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));

        assertThat(send("POST", "/api/auth/register", "10.0.0.8").getStatus()).isEqualTo(200);
    }

    @Test
    void theForwardedAddressIsUsedOnlyWhenTrusted() throws Exception {
        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest request = request("POST", "/api/auth/login", "10.0.0.9");
            request.addHeader("X-Forwarded-For", "203.0.113." + (i + 1));
            filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        }

        // Not trusted by default: all ten counted against the remote address.
        assertThat(send("POST", "/api/auth/login", "10.0.0.9").getStatus()).isEqualTo(429);
    }

    private MockHttpServletResponse send(String method, String path, String remoteAddress) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(method, path, remoteAddress), response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletRequest request(String method, String path, String remoteAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(remoteAddress);
        return request;
    }
}
