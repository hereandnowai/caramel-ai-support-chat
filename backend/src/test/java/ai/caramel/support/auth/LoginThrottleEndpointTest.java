package ai.caramel.support.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.caramel.support.AuthTestSupport;
import ai.caramel.support.MutableClock;
import ai.caramel.support.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * User Story 5 scenario 3, FR-023, FR-008: after 5 wrong passwords for one email, the next sign-in
 * is refused with {@code 429} even with the correct password, until the delay has passed. An
 * unregistered email gets the same sequence, so the throttle does not reveal registration.
 */
@SpringBootTest(properties = "spring.ai.google.genai.api-key=test-key-not-real")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE) // a failure dump would print passwords and tokens
@Import(TestcontainersConfiguration.class)
class LoginThrottleEndpointTest {

    private static final String PASSWORD = "correct-horse-battery-staple-42";
    private static final String WRONG = "not-the-right-password-9";

    /** One clock for the whole context: the throttle reads it. */
    private static final MutableClock CLOCK = new MutableClock(Instant.parse("2026-11-28T09:00:00Z"));

    /** Overrides the {@code clock} bean from {@code ClockConfig}. */
    @TestBean(name = "clock")
    private Clock clock;

    static Clock clock() {
        return CLOCK;
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ChatModel chatModel;

    @Test
    void theSixthAttemptIsRefusedEvenWithTheCorrectPasswordUntilTheDelayPasses() throws Exception {
        String email = AuthTestSupport.uniqueEmail();
        register(email);

        for (int i = 0; i < 5; i++) {
            MockHttpServletResponse wrong = login(email, WRONG);
            assertThat(wrong.getStatus()).isEqualTo(401);
            assertThat(code(wrong)).isEqualTo("INVALID_CREDENTIALS");
        }

        MockHttpServletResponse refused = login(email, PASSWORD);
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(code(refused)).isEqualTo("RATE_LIMITED");
        int retryAfter = Integer.parseInt(refused.getHeader("Retry-After"));
        assertThat(retryAfter).isBetween(1, 30);
        assertThat((Integer) JsonPath.read(refused.getContentAsString(), "$.retryAfterSeconds"))
                .isEqualTo(retryAfter);

        CLOCK.advance(Duration.ofSeconds(retryAfter));

        assertThat(login(email, PASSWORD).getStatus()).isEqualTo(200);
    }

    @Test
    void anUnregisteredEmailGetsTheSameSequenceOfStatusesAndCodes() throws Exception {
        String registered = AuthTestSupport.uniqueEmail();
        register(registered);
        String unregistered = AuthTestSupport.uniqueEmail();

        List<String> registeredSequence = new ArrayList<>();
        List<String> unregisteredSequence = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            registeredSequence.add(outcome(login(registered, WRONG)));
            unregisteredSequence.add(outcome(login(unregistered, WRONG)));
        }

        assertThat(unregisteredSequence).isEqualTo(registeredSequence);
        assertThat(unregisteredSequence).containsExactly(
                "401 INVALID_CREDENTIALS", "401 INVALID_CREDENTIALS", "401 INVALID_CREDENTIALS",
                "401 INVALID_CREDENTIALS", "401 INVALID_CREDENTIALS", "429 RATE_LIMITED");
    }

    @Test
    void aThrottledEmailDoesNotBlockAnotherEmail() throws Exception {
        String throttled = AuthTestSupport.uniqueEmail();
        for (int i = 0; i < 5; i++) {
            login(throttled, WRONG);
        }
        assertThat(login(throttled, WRONG).getStatus()).isEqualTo(429);

        String other = AuthTestSupport.uniqueEmail();
        register(other);

        assertThat(login(other, PASSWORD).getStatus()).isEqualTo(200);
    }

    private void register(String email) throws Exception {
        mvc.perform(post("/api/auth/register")
                        .with(csrf())
                        .with(AuthTestSupport.randomClientAddress())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated());
    }

    private MockHttpServletResponse login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .with(AuthTestSupport.randomClientAddress())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andReturn().getResponse();
    }

    private static String outcome(MockHttpServletResponse response) throws Exception {
        return response.getStatus() + " " + code(response);
    }

    private static String code(MockHttpServletResponse response) throws Exception {
        return JsonPath.read(response.getContentAsString(), "$.code");
    }
}
