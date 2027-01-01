package com.MyChart.sessions;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.web.http.CookieSerializer;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The session cookie keeps its protections now that sessions live in the database. */
class SessionCookieConfigTest {
    private static String cookie(MockEnvironment environment) {
        CookieSerializer serializer = new SessionCookieConfig().sessionCookie(environment);
        MockHttpServletResponse response = new MockHttpServletResponse();
        serializer.writeCookieValue(new CookieSerializer.CookieValue(new MockHttpServletRequest(), response, "session-id"));
        return response.getHeader("Set-Cookie");
    }

    @Test
    void byDefaultTheCookieIsSecureHttpOnlyStrictAndCalledJsessionid() {
        String header = cookie(new MockEnvironment());
        assertTrue(header.startsWith("JSESSIONID="), header);
        assertTrue(header.contains("; Secure") && header.contains("; HttpOnly") && header.contains("SameSite=Strict")
                && header.contains("Path=/"), header);
    }

    @Test
    void theApplicationSettingsAreFollowed() {
        String header = cookie(new MockEnvironment().withProperty("server.servlet.session.cookie.secure", "false")
                .withProperty("server.servlet.session.cookie.same-site", "lax"));
        assertTrue(!header.contains("Secure") && header.contains("SameSite=Lax") && header.contains("HttpOnly"), header);
    }
}
