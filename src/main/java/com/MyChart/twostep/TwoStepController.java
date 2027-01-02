package com.MyChart.twostep;

import com.MyChart.sessions.SessionDirectory;
import com.MyChart.models.Account;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.services.AccountService;
import com.MyChart.services.LoginAttemptService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/auth/two-step")
@Profile({"local", "staging", "prod"})
public class TwoStepController {
    public record CodeRequest(@NotBlank @Size(max = 20) String code) {}

    public record PasswordRequest(@NotBlank @Size(max = 200) String password) {}

    public record RecoveryCodesResponse(List<String> recoveryCodes) {}

    private final TwoStepService twoStep;
    private final AccountRepository accounts;
    private final AccountService accountService;
    private final LoginAttemptService attempts;
    private final SessionDirectory sessions;
    private final com.MyChart.services.AccessLogService log;

    public TwoStepController(TwoStepService twoStep, AccountRepository accounts, AccountService accountService,
                             LoginAttemptService attempts, SessionDirectory sessions, com.MyChart.services.AccessLogService log) {
        this.sessions = sessions;
        this.log = log;
        this.twoStep = twoStep;
        this.accounts = accounts;
        this.accountService = accountService;
        this.attempts = attempts;
    }

    @GetMapping
    public TwoStepService.Status status(Authentication authentication) {
        return twoStep.status(account(authentication));
    }

    @PostMapping("/setup")
    public TwoStepService.Setup setup(Authentication authentication, HttpServletRequest request) {
        return twoStep.begin(account(authentication), request.getSession());
    }

    @PostMapping("/enable")
    public RecoveryCodesResponse enable(@Valid @RequestBody CodeRequest body, Authentication authentication,
                                        HttpServletRequest request, HttpServletResponse response) {
        Account account = account(authentication);
        List<String> codes = twoStep.enable(account, body.code(), request.getSession());
        // A security change: every other session signs in again. (Before finishing below, which changes this
        // session's id.)
        sessions.endOthers(account.getEmail(), request);
        // Someone who had to turn it on before using the app has now proved both steps.
        if (TwoStepSessions.holding(authentication, TwoStepSessions.SETUP)) finish(account, request, response);
        log.security(com.MyChart.models.AccessAction.TWO_STEP_ENABLE, com.MyChart.models.AccessOutcome.ALLOWED, account.getEmail(), null);
        return new RecoveryCodesResponse(codes);
    }

    /** The second step of signing in. Wrong codes count towards the same lock as wrong passwords. */
    @PostMapping("/verify")
    public ResponseEntity<?> verify(@Valid @RequestBody CodeRequest body, Authentication authentication,
                                    HttpServletRequest request, HttpServletResponse response) {
        Account account = account(authentication);
        if (account.isLockedAt(Instant.now())) return locked(request);
        if (!twoStep.verify(account, body.code())) {
            log.security(com.MyChart.models.AccessAction.TWO_STEP_VERIFY, com.MyChart.models.AccessOutcome.DENIED, account.getEmail(), null);
            attempts.recordFailure(account.getEmail(), request.getRemoteAddr());
            if (accounts.findByEmail(account.getEmail()).map(a -> a.isLockedAt(Instant.now())).orElse(false)) {
                return locked(request);
            }
            return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "That code didn't work. Enter the newest code from your app, or one of your recovery codes."));
        }
        attempts.recordSuccess(account.getEmail());
        finish(account, request, response);
        log.security(com.MyChart.models.AccessAction.SIGN_IN, com.MyChart.models.AccessOutcome.ALLOWED, account.getEmail(), null);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/recovery-codes")
    public RecoveryCodesResponse replaceRecoveryCodes(@Valid @RequestBody CodeRequest body, Authentication authentication) {
        return new RecoveryCodesResponse(twoStep.replaceRecoveryCodes(account(authentication), body.code()));
    }

    @PostMapping("/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@Valid @RequestBody PasswordRequest body, Authentication authentication, HttpServletRequest request) {
        Account account = account(authentication);
        twoStep.disable(account, body.password());
        sessions.endOthers(account.getEmail(), request);
        log.security(com.MyChart.models.AccessAction.TWO_STEP_DISABLE, com.MyChart.models.AccessOutcome.ALLOWED, account.getEmail(), null);
    }

    private void finish(Account account, HttpServletRequest request, HttpServletResponse response) {
        UserDetails user = accountService.loadUserByUsername(account.getEmail());
        TwoStepSessions.complete(user, user.getAuthorities(), request, response);
        sessions.signedIn(request, account.getEmail());
    }

    private ResponseEntity<ProblemDetail> locked(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(LoginAttemptService.LOCK_DURATION.toSeconds()))
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many wrong codes. Try again in 15 minutes."));
    }

    private Account account(Authentication authentication) {
        Account account = accounts.findByEmail(authentication.getName())
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        if (!account.isEnabled()) throw new AccessDeniedException("Access denied");
        return account;
    }
}
