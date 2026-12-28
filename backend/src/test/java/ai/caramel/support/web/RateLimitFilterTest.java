package ai.caramel.support.web;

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
 * FR-021, SC-009: 20 chat messages per minute per signed-in user, not per client address, with
 * {@code 429} and {@code Retry-After} over the limit (research A-11).
 */
class RateLimitFilterTest {

    private static final String SHARED_ADDRESS = "10.0.0.1";

    private MutableClock clock;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-11-14T10:00:00Z"));
        filter = new RateLimitFilter(TestSettings.defaults(), clock, new ObjectMapper());
    }

    @Test
    void allowsTwentyMessagesPerMinuteForOneUserAndRejectsTheTwentyFirst() throws Exception {
        for (int i = 0; i < 20; i++) {
            assertThat(post("user-1", SHARED_ADDRESS).getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse rejected = post("user-1", SHARED_ADDRESS);

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isNotNull();
        assertThat(Integer.parseInt(rejected.getHeader("Retry-After"))).isBetween(1, 60);
        assertThat(rejected.getContentAsString()).contains("RATE_LIMITED").contains("retryAfterSeconds");
    }

    @Test
    void twoUsersOnTheSameAddressEachGetTwenty() throws Exception {
        for (int i = 0; i < 20; i++) {
            assertThat(post("user-a", SHARED_ADDRESS).getStatus()).isEqualTo(200);
            assertThat(post("user-b", SHARED_ADDRESS).getStatus()).isEqualTo(200);
        }

        assertThat(post("user-a", SHARED_ADDRESS).getStatus()).isEqualTo(429);
        assertThat(post("user-b", SHARED_ADDRESS).getStatus()).isEqualTo(429);
    }

    @Test
    void oneUserIsLimitedAcrossAddresses() throws Exception {
        for (int i = 0; i < 20; i++) {
            post("user-roaming", "10.0.1." + (i + 1));
        }

        assertThat(post("user-roaming", "10.0.2.1").getStatus()).isEqualTo(429);
    }

    @Test
    void theWindowSlidesAfterOneMinute() throws Exception {
        for (int i = 0; i < 20; i++) {
            post("user-3", SHARED_ADDRESS);
        }
        assertThat(post("user-3", SHARED_ADDRESS).getStatus()).isEqualTo(429);

        clock.advance(Duration.ofSeconds(61));

        assertThat(post("user-3", SHARED_ADDRESS).getStatus()).isEqualTo(200);
    }

    @Test
    void deleteIsNotLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            post("user-4", SHARED_ADDRESS);
        }
        for (int i = 0; i < 25; i++) {
            assertThat(send("DELETE", "/api/chat/11111111-1111-4111-8111-111111111111", "user-4",
                    SHARED_ADDRESS).getStatus()).isEqualTo(200);
        }
    }

    @Test
    void aRequestWithNoPrincipalPassesThroughUnchanged() throws Exception {
        for (int i = 0; i < 25; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/chat");
            request.setRemoteAddr(SHARED_ADDRESS);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            assertThat(chain.getRequest()).isSameAs(request);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeader("Retry-After")).isNull();
        }
    }

    private MockHttpServletResponse post(String userId, String remoteAddress) throws Exception {
        return send("POST", "/api/chat", userId, remoteAddress);
    }

    private MockHttpServletResponse send(String method, String path, String userId, String remoteAddress)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(remoteAddress);
        request.setUserPrincipal(() -> userId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
