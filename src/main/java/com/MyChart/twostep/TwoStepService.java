package com.MyChart.twostep;

import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.utils.PasswordHasher;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Two-step sign-in: after the password, a 6-digit code from an authenticator app (or a one-time recovery code).
 * Roles listed in {@code MYCHART_TWO_STEP_REQUIRED_ROLES} must turn it on before they can use the app.
 */
@Service
public class TwoStepService {
    public static final String ISSUER = "MyChart Ethiopia";
    static final String PENDING_SECRET = "mychart.twoStep.pendingSecret";
    private static final int RECOVERY_CODES = 10;
    private static final String RECOVERY_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public enum AfterPassword { SIGNED_IN, CODE_NEEDED, SETUP_NEEDED }

    public record Status(boolean enabled, boolean required, long recoveryCodesLeft) {}

    public record Setup(String secret, String uri) {}

    private final TwoStepRepository twoSteps;
    private final RecoveryCodeRepository recoveryCodes;
    private final SecretBox box;
    private final PasswordHasher hasher;
    private final Set<AccountRole> requiredRoles;
    private final Clock clock;

    @Autowired
    public TwoStepService(TwoStepRepository twoSteps, RecoveryCodeRepository recoveryCodes, SecretBox box,
                          PasswordHasher hasher, @Value("${mychart.two-step.required-roles:}") String requiredRoles) {
        this(twoSteps, recoveryCodes, box, hasher, requiredRoles, Clock.systemUTC());
    }

    TwoStepService(TwoStepRepository twoSteps, RecoveryCodeRepository recoveryCodes, SecretBox box,
                   PasswordHasher hasher, String requiredRoles, Clock clock) {
        this.twoSteps = twoSteps;
        this.recoveryCodes = recoveryCodes;
        this.box = box;
        this.hasher = hasher;
        this.clock = clock;
        EnumSet<AccountRole> roles = EnumSet.noneOf(AccountRole.class);
        Arrays.stream(requiredRoles.split(",")).map(String::trim).filter(role -> !role.isEmpty())
                .forEach(role -> roles.add(AccountRole.valueOf(role.toUpperCase(Locale.ROOT))));
        this.requiredRoles = roles;
    }

    public boolean required(AccountRole role) {
        return requiredRoles.contains(role);
    }

    @Transactional(readOnly = true)
    public AfterPassword afterPassword(Account account) {
        if (twoSteps.existsById(account.getId())) return AfterPassword.CODE_NEEDED;
        return required(account.getRole()) ? AfterPassword.SETUP_NEEDED : AfterPassword.SIGNED_IN;
    }

    @Transactional(readOnly = true)
    public Status status(Account account) {
        boolean enabled = twoSteps.existsById(account.getId());
        return new Status(enabled, required(account.getRole()),
                enabled ? recoveryCodes.countByAccountIdAndUsedAtIsNull(account.getId()) : 0);
    }

    /** A new secret for the authenticator app. Kept in the session until the person proves their app has it. */
    @Transactional(readOnly = true)
    public Setup begin(Account account, HttpSession session) {
        if (twoSteps.existsById(account.getId())) throw new ConflictException("Two-step sign-in is already on");
        // Asking twice, even at the same moment (a double click, or two tabs), shows the same secret, so the code
        // the person types matches the secret that is enabled.
        String secret;
        synchronized (("mychart-two-step-setup:" + account.getId()).intern()) {
            secret = session.getAttribute(PENDING_SECRET) instanceof String pending ? pending : Totp.newSecret();
            session.setAttribute(PENDING_SECRET, secret);
        }
        return new Setup(secret, Totp.uri(ISSUER, account.getEmail(), secret));
    }

    /** Turns two-step sign-in on once a code from the app matches. Returns the recovery codes, shown once. */
    @Transactional
    public List<String> enable(Account account, String code, HttpSession session) {
        if (twoSteps.existsById(account.getId())) throw new ConflictException("Two-step sign-in is already on");
        Object pending = session.getAttribute(PENDING_SECRET);
        if (!(pending instanceof String secret)) throw new BadRequestException("Start setting up two-step sign-in again");
        OptionalLong step = Totp.match(secret, code, clock.instant(), 0);
        if (step.isEmpty()) {
            throw new BadRequestException("That code didn't match. Check that the time on your phone is correct and enter the newest code.");
        }
        twoSteps.save(new TwoStep(account.getId(), box.seal(secret), clock.instant(), step.getAsLong()));
        session.removeAttribute(PENDING_SECRET);
        return newRecoveryCodes(account);
    }

    /** True if the code from the app, or an unused recovery code, is right. Each code works once. */
    @Transactional
    public boolean verify(Account account, String code) {
        TwoStep twoStep = twoSteps.findForUpdate(account.getId()).orElse(null);
        if (twoStep == null || code == null) return false;
        Instant now = clock.instant();
        OptionalLong step = Totp.match(box.open(twoStep.getSecretCiphertext()), code, now, twoStep.getLastUsedStep());
        if (step.isPresent()) {
            twoStep.setLastUsedStep(step.getAsLong());
            return true;
        }
        String recovery = normalizeRecovery(code);
        if (recovery == null) return false;
        for (RecoveryCode candidate : recoveryCodes.findByAccountIdAndUsedAtIsNull(account.getId())) {
            if (hasher.matches(recovery, candidate.getCodeHash())) {
                candidate.setUsedAt(now);
                return true;
            }
        }
        return false;
    }

    /** Replaces all recovery codes. Needs a current code, so a stolen session alone cannot do it. */
    @Transactional
    public List<String> replaceRecoveryCodes(Account account, String code) {
        if (!twoSteps.existsById(account.getId())) throw new BadRequestException("Two-step sign-in is off");
        if (!verify(account, code)) throw new BadRequestException("That code didn't work");
        return newRecoveryCodes(account);
    }

    @Transactional
    public void disable(Account account, String password) {
        if (required(account.getRole())) {
            throw new BadRequestException("Your clinic role requires two-step sign-in, so it can't be turned off.");
        }
        if (password == null || !hasher.matches(password, account.getPasswordHash())) {
            throw new BadRequestException("That password isn't right");
        }
        recoveryCodes.deleteByAccount(account.getId());
        twoSteps.deleteById(account.getId());
    }

    private List<String> newRecoveryCodes(Account account) {
        recoveryCodes.deleteByAccount(account.getId());
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            StringBuilder code = new StringBuilder();
            for (int c = 0; c < 10; c++) {
                if (c == 5) code.append('-');
                code.append(RECOVERY_ALPHABET.charAt(RANDOM.nextInt(RECOVERY_ALPHABET.length())));
            }
            codes.add(code.toString());
            recoveryCodes.save(new RecoveryCode(account.getId(), hasher.hash(code.toString())));
        }
        return codes;
    }

    /** Recovery codes look like {@code abcde-fghjk}; case, spaces and the dash are forgiven. */
    static String normalizeRecovery(String code) {
        String clean = code.toLowerCase(Locale.ROOT).replaceAll("[\\s-]", "");
        if (clean.length() != 10 || !clean.chars().allMatch(c -> RECOVERY_ALPHABET.indexOf(c) >= 0)) return null;
        return clean.substring(0, 5) + "-" + clean.substring(5);
    }
}
