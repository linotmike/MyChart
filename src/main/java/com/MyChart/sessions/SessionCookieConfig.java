package com.MyChart.sessions;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * The session cookie, set explicitly from the {@code server.servlet.session.cookie.*} settings. Sessions live in
 * the database (Spring Session), whose own cookie would otherwise be called SESSION without Secure, HttpOnly or
 * SameSite. Defaults are the safe ones: JSESSIONID, Secure, HttpOnly, SameSite=Strict, path /. Only the local
 * profile turns Secure off, for plain-HTTP development on this computer.
 */
@Configuration(proxyBeanMethods = false)
public class SessionCookieConfig {
    @Bean
    CookieSerializer sessionCookie(Environment environment) {
        DefaultCookieSerializer cookie = new DefaultCookieSerializer();
        cookie.setCookieName(environment.getProperty("server.servlet.session.cookie.name", "JSESSIONID"));
        cookie.setUseSecureCookie(environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, true));
        cookie.setUseHttpOnlyCookie(environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class, true));
        String sameSite = environment.getProperty("server.servlet.session.cookie.same-site", "strict");
        cookie.setSameSite(sameSite.substring(0, 1).toUpperCase() + sameSite.substring(1).toLowerCase());
        cookie.setCookiePath("/");
        return cookie;
    }
}
