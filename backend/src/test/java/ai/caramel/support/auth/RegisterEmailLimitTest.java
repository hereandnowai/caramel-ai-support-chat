package ai.caramel.support.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.caramel.support.AuthTestSupport;
import ai.caramel.support.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * User Story 5 scenario 5, FR-022: at most 5 sign-ups per hour for one email address, counted
 * across client addresses. Each request comes from a different address, so only the per-email
 * limit can refuse it.
 */
@SpringBootTest(properties = "spring.ai.google.genai.api-key=test-key-not-real")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE) // a failure dump would print passwords and tokens
@Import(TestcontainersConfiguration.class)
class RegisterEmailLimitTest {

    private static final String PASSWORD = "correct-horse-battery-staple-42";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ChatModel chatModel;

    @Test
    void theSixthSignUpForOneEmailInAnHourIsRefused() throws Exception {
        String email = AuthTestSupport.uniqueEmail();

        assertThat(register(email).getStatus()).isEqualTo(201);
        for (int i = 0; i < 4; i++) {
            MockHttpServletResponse taken = register(email);
            assertThat(taken.getStatus()).isEqualTo(409);
            assertThat(code(taken)).isEqualTo("EMAIL_UNAVAILABLE");
        }

        MockHttpServletResponse refused = register(email);

        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(code(refused)).isEqualTo("RATE_LIMITED");
        int retryAfter = Integer.parseInt(refused.getHeader("Retry-After"));
        assertThat(retryAfter).isBetween(1, 3600);
        assertThat((Integer) JsonPath.read(refused.getContentAsString(), "$.retryAfterSeconds"))
                .isEqualTo(retryAfter);
    }

    @Test
    void theLimitCountsTheNormalizedEmail() throws Exception {
        String email = AuthTestSupport.uniqueEmail();
        register(email);
        for (int i = 0; i < 4; i++) {
            register(i % 2 == 0 ? email.toUpperCase(Locale.ROOT) : email);
        }

        assertThat(register(email.toUpperCase(Locale.ROOT)).getStatus()).isEqualTo(429);
    }

    @Test
    void aDifferentEmailIsNotAffected() throws Exception {
        String email = AuthTestSupport.uniqueEmail();
        for (int i = 0; i < 5; i++) {
            register(email);
        }
        assertThat(register(email).getStatus()).isEqualTo(429);

        assertThat(register(AuthTestSupport.uniqueEmail()).getStatus()).isEqualTo(201);
    }

    private MockHttpServletResponse register(String email) throws Exception {
        return mvc.perform(post("/api/auth/register")
                        .with(csrf())
                        .with(AuthTestSupport.randomClientAddress())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andReturn().getResponse();
    }

    private static String code(MockHttpServletResponse response) throws Exception {
        return JsonPath.read(response.getContentAsString(), "$.code");
    }
}
