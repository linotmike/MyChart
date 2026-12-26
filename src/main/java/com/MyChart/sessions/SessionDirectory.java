package com.MyChart.sessions;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The signed-in sessions on this server, so people can see where they are signed in and end any of them, and so a
 * password reset or a disabled account ends every session at once. Each session gets a random handle; the
 * servlet session id is never shown.
 *
 * <p>Sessions live in this server's memory, as the servlet sessions themselves do. Moving sessions to a shared
 * store for several servers (backlog R15) moves this directory with them.
 */
@Component
public class SessionDirectory implements HttpSessionListener {
    static final String HANDLE = "mychart.sessionHandle";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** One signed-in session. {@code checkedAt} is when the account was last confirmed enabled. */
    static final class Entry {
        final String handle;
        final String email;
        final Instant signedInAt;
        final String ipAddress;
        final String device;
        final HttpSession session;
        volatile Instant lastSeenAt;
        volatile Instant checkedAt;

        Entry(String handle, String email, Instant now, String ipAddress, String device, HttpSession session) {
            this.handle = handle;
            this.email = email;
            this.signedInAt = now;
            this.ipAddress = ipAddress;
            this.device = device;
            this.session = session;
            this.lastSeenAt = now;
            this.checkedAt = now;
        }
    }

    public record SessionView(String id, boolean current, Instant signedInAt, Instant lastSeenAt, String device,
                              String ipAddress) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * Registers the session at the moment of sign-in. The sign-in request itself never reaches the activity filter,
     * so without this a device that has just signed in would be missing from the list and from "sign out everywhere".
     */
    public void signedIn(HttpServletRequest request, String email) {
        HttpSession session = request.getSession(false);
        if (session != null) seen(session, email, request);
    }

    /** Records activity on a signed-in session, registering it on its first request. */
    Entry seen(HttpSession session, String email, HttpServletRequest request) {
        Instant now = Instant.now();
        String handle = (String) session.getAttribute(HANDLE);
        Entry entry = handle == null ? null : entries.get(handle);
        if (entry == null || !entry.email.equals(normal(email))) {
            handle = newHandle();
            entry = new Entry(handle, normal(email), now, request.getRemoteAddr(), device(request.getHeader("User-Agent")), session);
            entries.put(handle, entry);
            session.setAttribute(HANDLE, handle);
        } else {
            entry.lastSeenAt = now;
        }
        return entry;
    }

    public List<SessionView> sessionsOf(String email, HttpServletRequest request) {
        String current = currentHandle(request);
        return entries.values().stream()
                .filter(entry -> entry.email.equals(normal(email)) && alive(entry))
                .sorted(Comparator.comparing((Entry entry) -> entry.lastSeenAt).reversed())
                .map(entry -> new SessionView(entry.handle, entry.handle.equals(current), entry.signedInAt,
                        entry.lastSeenAt, entry.device, entry.ipAddress))
                .toList();
    }

    /** Ends one of this account's sessions. Returns false if there is no such session. */
    public boolean end(String email, String handle) {
        Entry entry = entries.get(handle);
        if (entry == null || !entry.email.equals(normal(email))) return false;
        invalidate(entry);
        return true;
    }

    /** Ends every session of the account except {@code keepHandle} (null ends them all); returns how many ended. */
    public int endAll(String email, String keepHandle) {
        int ended = 0;
        for (Entry entry : List.copyOf(entries.values())) {
            if (entry.email.equals(normal(email)) && !entry.handle.equals(keepHandle)) {
                invalidate(entry);
                ended++;
            }
        }
        return ended;
    }

    public static String currentHandle(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        try {
            return session == null ? null : (String) session.getAttribute(HANDLE);
        } catch (IllegalStateException alreadyEnded) {
            return null;
        }
    }

    void invalidate(Entry entry) {
        entries.remove(entry.handle);
        try {
            entry.session.invalidate();
        } catch (IllegalStateException alreadyEnded) {
            // Ended already, for example by its own sign-out.
        }
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        try {
            Object handle = event.getSession().getAttribute(HANDLE);
            if (handle != null) entries.remove(handle.toString());
        } catch (IllegalStateException alreadyEnded) {
            // Nothing to read; listing removes such entries anyway.
        }
    }

    private boolean alive(Entry entry) {
        try {
            entry.session.getLastAccessedTime();
            return true;
        } catch (IllegalStateException ended) {
            entries.remove(entry.handle);
            return false;
        }
    }

    private static String newHandle() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String normal(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /** A short description such as "Chrome on Windows", from the browser's User-Agent. */
    static String device(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return "Unknown device";
        String ua = userAgent.toLowerCase(Locale.ROOT);
        String browser = ua.contains("edg/") ? "Edge" : ua.contains("opr/") || ua.contains("opera") ? "Opera"
                : ua.contains("firefox/") ? "Firefox" : ua.contains("chrome/") || ua.contains("crios/") ? "Chrome"
                : ua.contains("safari/") ? "Safari" : "Browser";
        String system = ua.contains("android") ? "Android" : ua.contains("iphone") ? "iPhone" : ua.contains("ipad") ? "iPad"
                : ua.contains("windows") ? "Windows" : ua.contains("mac os x") || ua.contains("macintosh") ? "Mac"
                : ua.contains("linux") ? "Linux" : null;
        return system == null ? browser : browser + " on " + system;
    }
}
