package com.MyChart.sessions;

import com.MyChart.repositories.AccountRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

/**
 * Notes each signed-in session's activity in the {@link SessionDirectory}. About once a minute per session it also
 * checks that the account is still enabled, and signs a disabled account's session out at once.
 * Sessions still waiting for the two-step code are not counted as signed in.
 */
public class SessionActivityFilter extends OncePerRequestFilter {
    private final Duration recheck;
    private final SessionDirectory directory;
    private final AccountRepository accounts;
    private final Consumer<HttpServletResponse> signedOut;
    private final com.MyChart.services.AccessLogService log;

    public SessionActivityFilter(SessionDirectory directory, AccountRepository accounts,
                                 com.MyChart.services.AccessLogService log, Duration recheck,
                                 Consumer<HttpServletResponse> signedOut) {
        this.log = log;
        this.recheck = recheck;
        this.directory = directory;
        this.accounts = accounts;
        this.signedOut = signedOut;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (signedIn(authentication)) {
            // With a session, the check runs about once a minute; without one there is nowhere to remember it, so it
            // runs on every request.
            Instant checkedAt = session == null ? Instant.EPOCH : directory.seen(session, authentication.getName(), request);
            Instant now = Instant.now();
            if (!checkedAt.plus(recheck).isAfter(now)) {
                if (session != null) directory.checked(session, now);
                // An account that is found and disabled is signed out. A missing one is refused by every access
                // check anyway.
                boolean disabled = accounts.findByEmail(authentication.getName()).map(a -> !a.isEnabled()).orElse(false);
                if (disabled) {
                    log.security(com.MyChart.models.AccessAction.SESSION_ENDED_ACCOUNT_DISABLED, com.MyChart.models.AccessOutcome.ALLOWED, authentication.getName(), null);
                    if (session != null) directory.endCurrent(session);
                    SecurityContextHolder.clearContext();
                    signedOut.accept(response);
                    return;
                }
            }
        }
        chain.doFilter(request, response);
    }

    private static boolean signedIn(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)
                && authentication.getAuthorities().stream().noneMatch(a -> a.getAuthority().startsWith("ROLE_TWO_STEP_"));
    }
}
