package com.MyChart.support;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpSession;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.util.WebUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Tests only. Sessions live in the database (Spring Session) and are found by their cookie, but MockMvc tests carry a
 * {@code MockHttpSession} from request to request with {@code .session(...)}. This filter makes such a mock session
 * behave like a browser: it sends the session cookie the server last set for it, and remembers the one the server
 * sets in the response (a new one after sign-in, none after sign-out). So every test that carries a session runs
 * against the real shared session store.
 */
@Configuration(proxyBeanMethods = false)
public class MockSessionCookies {
    static final String COOKIE = "JSESSIONID";
    private static final String REMEMBERED = MockSessionCookies.class.getName() + ".cookie";

    /** The session cookie the server last set for this test session (null before sign-in or after sign-out). */
    public static String cookieOf(HttpSession session) {
        return (String) session.getAttribute(REMEMBERED);
    }

    @Bean
    FilterRegistrationBean<Filter> mockSessionCookieFilter() {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
            MockHttpServletRequest mock = WebUtils.getNativeRequest(request, MockHttpServletRequest.class);
            MockHttpServletResponse mockResponse = WebUtils.getNativeResponse(response, MockHttpServletResponse.class);
            HttpSession carried = mock == null ? null : mock.getSession(false);
            if (carried != null && carried.getAttribute(REMEMBERED) instanceof String value
                    && (mock.getCookies() == null || Arrays.stream(mock.getCookies()).noneMatch(c -> c.getName().equals(COOKIE)))) {
                List<Cookie> cookies = new ArrayList<>(mock.getCookies() == null ? List.of() : Arrays.asList(mock.getCookies()));
                cookies.add(new Cookie(COOKIE, value));
                mock.setCookies(cookies.toArray(Cookie[]::new));
                System.out.println("[cookie-bridge] sent " + mock.getMethod() + " " + mock.getRequestURI() + " " + value.substring(0, 8));
            }
            chain.doFilter(request, response);
            if (carried != null && mockResponse != null) {
                Cookie set = null;
                for (Cookie cookie : mockResponse.getCookies()) if (cookie.getName().equals(COOKIE)) set = cookie;
                System.out.println("[cookie-bridge] after " + mock.getMethod() + " " + mock.getRequestURI() + " status=" + mockResponse.getStatus()
                        + " set=" + (set == null ? "none" : set.getValue().isEmpty() ? "empty" : set.getValue().substring(0, 8) + " maxAge=" + set.getMaxAge())
                        + " headers=" + mockResponse.getHeaders("Set-Cookie"));
                if (set != null) {
                    try {
                        if (set.getMaxAge() == 0 || set.getValue().isEmpty()) carried.removeAttribute(REMEMBERED);
                        else carried.setAttribute(REMEMBERED, set.getValue());
                    } catch (IllegalStateException invalidated) {
                        // The test's own mock session was invalidated; nothing to remember.
                    }
                }
            }
        });
        registration.setOrder(Integer.MIN_VALUE); // before Spring Session's filter
        return registration;
    }
}
