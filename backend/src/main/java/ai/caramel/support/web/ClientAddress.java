package ai.caramel.support.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The client address used for per-address limits (the 001 rule, research A-11): the remote
 * address, or the first {@code X-Forwarded-For} value only when the deployment says a trusted
 * proxy sets that header ({@code support.rate-limit.trust-forwarded-for}).
 */
public final class ClientAddress {

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private ClientAddress() {
    }

    public static String of(HttpServletRequest request, boolean trustForwardedFor) {
        if (trustForwardedFor) {
            String forwarded = request.getHeader(FORWARDED_FOR);
            if (forwarded != null && !forwarded.isBlank()) {
                String first = forwarded.split(",", 2)[0].trim();
                if (!first.isEmpty()) {
                    return first;
                }
            }
        }
        return request.getRemoteAddr();
    }
}
