package com.MyChart.services;

import com.MyChart.repositories.AccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing.
 *
 * <ul>
 *   <li>An account is locked for {@link #LOCK_DURATION} after {@link #MAX_FAILURES} consecutive wrong
 *   passwords. The lock lives in the database, so it holds across server instances. A successful sign-in or
 *   a password reset clears it.</li>
 *   <li>Unknown emails are tracked in memory with the same limit, so the response never reveals whether an
 *   account exists.</li>
 *   <li>Each client address may fail {@link #MAX_FAILURES_PER_ADDRESS} times per window, across all emails,
 *   which stops one client spraying many accounts. This part is per server instance.</li>
 * </ul>
 */
@Service
public class LoginAttemptService {
    public static final int MAX_FAILURES = 5;
    public static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    static final int MAX_FAILURES_PER_ADDRESS = 30;
    private static final int MAX_TRACKED_KEYS = 50_000;

    private final AccountRepository accounts;
    private final Clock clock;
    private final Map<String, Deque<Instant>> unknownEmails = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> addresses = new ConcurrentHashMap<>();

    @Autowired
    public LoginAttemptService(AccountRepository accounts) {
        this(accounts, Clock.systemUTC());
    }

    LoginAttemptService(AccountRepository accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }

    /** True when this attempt must be refused without checking the password. */
    @Transactional(readOnly = true)
    public boolean isBlocked(String rawEmail, String address) {
        Instant now = clock.instant();
        if (recent(addresses, address, now) >= MAX_FAILURES_PER_ADDRESS) return true;
        String email = normalize(rawEmail);
        return accounts.findByEmail(email).map(account -> account.isLockedAt(now))
                .orElseGet(() -> recent(unknownEmails, email, now) >= MAX_FAILURES);
    }

    @Transactional
    public void recordFailure(String rawEmail, String address) {
        Instant now = clock.instant();
        record(addresses, address, now);
        String email = normalize(rawEmail);
        accounts.findByEmail(email).ifPresentOrElse(account -> {
            if (account.isLockedAt(now)) return;
            int failures = account.getFailedLoginCount() + 1;
            if (failures >= MAX_FAILURES) {
                account.setFailedLoginCount(0);
                account.setLockedUntil(now.plus(LOCK_DURATION));
            } else {
                account.setFailedLoginCount(failures);
            }
        }, () -> record(unknownEmails, email, now));
    }

    @Transactional
    public void recordSuccess(String rawEmail) {
        accounts.findByEmail(normalize(rawEmail)).ifPresent(LoginAttemptService::clear);
    }

    static void clear(com.MyChart.models.Account account) {
        account.setFailedLoginCount(0);
        account.setLockedUntil(null);
    }

    private int recent(Map<String, Deque<Instant>> map, String key, Instant now) {
        Deque<Instant> times = map.get(key == null ? "" : key);
        if (times == null) return 0;
        synchronized (times) {
            prune(times, now);
            return times.size();
        }
    }

    private void record(Map<String, Deque<Instant>> map, String key, Instant now) {
        if (map.size() > MAX_TRACKED_KEYS) map.clear();
        Deque<Instant> times = map.computeIfAbsent(key == null ? "" : key, ignored -> new ArrayDeque<>());
        synchronized (times) {
            prune(times, now);
            times.addLast(now);
        }
    }

    private static void prune(Deque<Instant> times, Instant now) {
        Instant cutoff = now.minus(LOCK_DURATION);
        while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) times.removeFirst();
    }

    private static String normalize(String email) {
        return email == null ? "" : com.MyChart.utils.EmailAddresses.normalize(email);
    }
}
