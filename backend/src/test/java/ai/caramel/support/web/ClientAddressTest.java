package ai.caramel.support.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** The 001 client-address rule (research A-11, data-model "Rate-limit windows"). */
class ClientAddressTest {

    @Test
    void ignoresForwardedForWhenNotTrusted() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "203.0.113.9");

        assertThat(ClientAddress.of(request, false)).isEqualTo("10.0.0.1");
    }

    @Test
    void usesTheFirstTrimmedForwardedForValueWhenTrusted() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "  203.0.113.9 , 198.51.100.2");

        assertThat(ClientAddress.of(request, true)).isEqualTo("203.0.113.9");
    }

    @Test
    void fallsBackToTheRemoteAddressWhenTheHeaderIsAbsent() {
        assertThat(ClientAddress.of(request("10.0.0.1"), true)).isEqualTo("10.0.0.1");
    }

    @Test
    void fallsBackToTheRemoteAddressWhenTheHeaderIsBlank() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "   ");

        assertThat(ClientAddress.of(request, true)).isEqualTo("10.0.0.1");
    }

    private static MockHttpServletRequest request(String remoteAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setRemoteAddr(remoteAddress);
        return request;
    }
}
