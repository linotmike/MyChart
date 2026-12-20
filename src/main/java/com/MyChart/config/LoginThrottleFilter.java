package com.MyChart.config;

import com.MyChart.services.LoginAttemptService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Refuses sign-in attempts for a locked email or a client address that has failed too often, before any password check. */
class LoginThrottleFilter extends OncePerRequestFilter {
    private final LoginAttemptService attempts;
    private final TooManyAttempts tooMany;

    interface TooManyAttempts {
        void write(HttpServletResponse response) throws IOException;
    }

    LoginThrottleFilter(LoginAttemptService attempts, TooManyAttempts tooMany) {
        this.attempts = attempts;
        this.tooMany = tooMany;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !("POST".equals(request.getMethod()) && "/api/v1/auth/login".equals(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (attempts.isBlocked(request.getParameter("email"), request.getRemoteAddr())) {
            tooMany.write(response);
            return;
        }
        chain.doFilter(request, response);
    }
}
