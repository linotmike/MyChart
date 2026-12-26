package com.MyChart.services;

import com.MyChart.dto.PasswordResetDtos.ConfirmResetRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.models.PasswordResetToken;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.PasswordResetTokenRepository;
import com.MyChart.utils.EmailAddresses;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Password reset by emailed link.
 *
 * <p>A request always looks the same to the caller, whether or not the account exists. Links are single-use,
 * expire after {@link #LINK_LIFETIME}, are stored only as a SHA-256 hash, and at most {@link #MAX_PER_HOUR}
 * are sent per account per hour. Using a link sets the new password, cancels every other open link, and
 * clears any sign-in lockout.
 */
@Service
public class PasswordResetService {
    public static final Duration LINK_LIFETIME = Duration.ofMinutes(30);
    static final int MAX_PER_HOUR = 3;
    private static final Logger logger = LoggerFactory.getLogger(PasswordResetService.class);

    private final AccountRepository accounts;
    private final PasswordResetTokenRepository tokens;
    private final PasswordHasher hasher;
    private final EmailService email;
    private final com.MyChart.sessions.SessionDirectory sessions;
    private final AccessLogService log;

    public PasswordResetService(AccountRepository accounts, PasswordResetTokenRepository tokens, PasswordHasher hasher,
                                EmailService email, com.MyChart.sessions.SessionDirectory sessions, AccessLogService log) {
        this.sessions = sessions;
        this.log = log;
        this.accounts = accounts;
        this.tokens = tokens;
        this.hasher = hasher;
        this.email = email;
    }

    @Transactional
    public void request(String rawEmail) {
        email.requireConfigured();
        Instant now = Instant.now();
        boolean known = accounts.findByEmail(EmailAddresses.normalize(rawEmail)).filter(a -> a.isEnabled()).isPresent();
        // The person asking sees the same answer either way; the log records whether the address has an account.
        log.security(com.MyChart.models.AccessAction.PASSWORD_RESET_REQUEST, known ? com.MyChart.models.AccessOutcome.ALLOWED : com.MyChart.models.AccessOutcome.DENIED, rawEmail, null);
        accounts.findByEmail(EmailAddresses.normalize(rawEmail)).filter(account -> account.isEnabled()).ifPresent(account -> {
            if (tokens.countByAccount_IdAndCreatedAtAfter(account.getId(), now.minus(1, ChronoUnit.HOURS)) >= MAX_PER_HOUR) {
                logger.info("Password reset limit reached for an account; no email sent");
                return;
            }
            String token = InvitationTokens.generate();
            Instant expires = now.plus(LINK_LIFETIME);
            tokens.save(new PasswordResetToken(account, InvitationTokens.hash(token), now, expires));
            String to = account.getEmail();
            // Send only once the token is committed, so the link in the email always works.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        email.sendPasswordReset(to, token, expires);
                    } catch (RuntimeException failure) {
                        logger.error("Password reset email could not be sent", failure);
                    }
                }
            });
        });
    }

    @Transactional
    public void confirm(ConfirmResetRequest request) {
        Instant now = Instant.now();
        PasswordResetToken token = tokens.findByTokenHash(InvitationTokens.hash(request.token()))
                .filter(found -> found.isUsableAt(now))
                .orElseThrow(() -> new BadRequestException("This reset link is invalid, expired, or already used. Request a new one."));
        var account = token.getAccount();
        if (!account.isEnabled()) {
            throw new BadRequestException("This reset link is invalid, expired, or already used. Request a new one.");
        }
        account.setPasswordHash(hasher.hash(request.password()));
        LoginAttemptService.clear(account);
        token.setUsedAt(now);
        tokens.useAllFor(account.getId(), now);
        // Whoever knew the old password is signed out everywhere.
        sessions.endAll(account.getEmail(), null);
        log.security(com.MyChart.models.AccessAction.PASSWORD_RESET, com.MyChart.models.AccessOutcome.ALLOWED, account.getEmail(), account.getId());
    }
}
