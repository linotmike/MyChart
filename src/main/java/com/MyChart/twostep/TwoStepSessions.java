package com.MyChart.twostep;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import java.util.Collection;
import java.util.List;

/**
 * A session between the password and the code holds only {@code ROLE_TWO_STEP_PENDING} (or
 * {@code ROLE_TWO_STEP_SETUP} for someone who must turn it on first), which opens nothing but the two-step
 * endpoints. Passing the second step swaps it for the account's real role under a new session id.
 */
public final class TwoStepSessions {
    public static final String PENDING = "TWO_STEP_PENDING", SETUP = "TWO_STEP_SETUP";
    private static final SecurityContextRepository REPOSITORY = new DelegatingSecurityContextRepository(
            new RequestAttributeSecurityContextRepository(), new HttpSessionSecurityContextRepository());

    private TwoStepSessions() {}

    public static void hold(Authentication authentication, String role, HttpServletRequest request, HttpServletResponse response) {
        replace(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))), request, response);
    }

    public static void complete(Object principal, Collection<? extends GrantedAuthority> authorities,
                                HttpServletRequest request, HttpServletResponse response) {
        newSession(request);
        replace(UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities), request, response);
    }

    public static boolean holding(Authentication authentication, String role) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_" + role));
    }

    private static void replace(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        REPOSITORY.saveContext(context, request, response);
    }

    /**
     * Moves this request to a new session with the old one's contents, and ends the old one, as signing in does
     * (session fixation protection). A request still running on the old session cannot write it back over this one.
     */
    static void newSession(HttpServletRequest request) {
        jakarta.servlet.http.HttpSession old = request.getSession(false);
        java.util.Map<String, Object> contents = new java.util.HashMap<>();
        if (old != null) {
            for (String name : java.util.Collections.list(old.getAttributeNames())) contents.put(name, old.getAttribute(name));
            old.invalidate();
        }
        jakarta.servlet.http.HttpSession fresh = request.getSession(true);
        contents.forEach(fresh::setAttribute);
    }

}
