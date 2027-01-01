package com.MyChart.sessions;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The signed-in sessions, so people can see where they are signed in and end any of them, and so a password reset,
 * a closed account or a disabled account ends every session at once. Each session gets a random handle; the
 * session id is never shown.
 *
 * <p>Sessions are kept in the database (Spring Session JDBC), so this works the same whichever of several MyChart
 * servers answers: what this directory knows about a session (handle, device, address, when it signed in) is kept as
 * attributes of the session itself, and the sessions of an account are found by its email, which the session store
 * indexes.
 */
@Component
public class SessionDirectory {
    public static final String HANDLE = "mychart.sessionHandle";
    public static final String EMAIL = "mychart.sessionEmail";
    public static final String SIGNED_IN_AT = "mychart.signedInAt";
    public static final String IP_ADDRESS = "mychart.ipAddress";
    public static final String DEVICE = "mychart.device";
    public static final String CHECKED_AT = "mychart.checkedAt";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record SessionView(String id, boolean current, Instant signedInAt, Instant lastSeenAt, String device,
                              String ipAddress) {}

    private final FindByIndexNameSessionRepository<? extends Session> store;

    public SessionDirectory(FindByIndexNameSessionRepository<? extends Session> store) {
        this.store = store;
    }

    /**
     * Registers the session at the moment of sign-in. The sign-in request itself never reaches the activity filter,
     * so without this a device that has just signed in would be missing from the list and from "sign out everywhere".
     */
    public void signedIn(HttpServletRequest request, String email) {
        HttpSession session = request.getSession(false);
        if (session != null) seen(session, email, request);
    }

    /**
     * Registers the session on its first signed-in request (or after the account changed), and returns when the
     * account was last confirmed enabled: {@link Instant#EPOCH} for a session that has never been checked.
     */
    Instant seen(HttpSession session, String email, HttpServletRequest request) {
        String handle = (String) session.getAttribute(HANDLE);
        if (handle == null || !normal(email).equals(session.getAttribute(EMAIL))) {
            session.setAttribute(HANDLE, newHandle());
            session.setAttribute(EMAIL, normal(email));
            // The store indexes sessions by this name, so every session of an account can be found and ended.
            session.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, normal(email));
            session.setAttribute(SIGNED_IN_AT, Instant.now());
            session.setAttribute(IP_ADDRESS, request.getRemoteAddr());
            session.setAttribute(DEVICE, device(request.getHeader("User-Agent")));
            session.setAttribute(CHECKED_AT, Instant.EPOCH);
            return Instant.EPOCH;
        }
        return session.getAttribute(CHECKED_AT) instanceof Instant checked ? checked : Instant.EPOCH;
    }

    /** Records that the account behind this session was just confirmed enabled. */
    void checked(HttpSession session, Instant when) {
        session.setAttribute(CHECKED_AT, when);
    }

    public List<SessionView> sessionsOf(String email, HttpServletRequest request) {
        String current = currentHandle(request);
        return sessionsOf(email).values().stream()
                .filter(session -> session.getAttribute(HANDLE) != null)
                .sorted(Comparator.comparing(Session::getLastAccessedTime).reversed())
                .map(session -> {
                    String handle = session.getAttribute(HANDLE);
                    return new SessionView(handle, handle.equals(current), session.getAttribute(SIGNED_IN_AT),
                            session.getLastAccessedTime(), session.getAttribute(DEVICE), session.getAttribute(IP_ADDRESS));
                })
                .toList();
    }

    /** Ends one of this account's sessions. Returns false if there is no such session. */
    public boolean end(String email, String handle) {
        for (Session session : sessionsOf(email).values()) {
            if (handle.equals(session.getAttribute(HANDLE))) {
                end(session.getId());
                return true;
            }
        }
        return false;
    }

    /**
     * Ends every session of the account, on every server, including one still waiting for its two-step code (a
     * password reset, a closed or disabled account). Returns how many ended.
     */
    public int endAll(String email) {
        int ended = 0;
        for (Session session : sessionsOf(email).values()) {
            end(session.getId());
            ended++;
        }
        return ended;
    }

    /**
     * Ends every other session of the account and keeps the one making this request ("sign out everywhere else",
     * a two-step change). Call it before the session id changes in this request: the store knows the session by the
     * id it had when the request began. Returns how many ended.
     */
    public int endOthers(String email, HttpServletRequest request) {
        HttpSession own = request.getSession(false);
        String keep = own == null ? null : own.getId();
        int ended = 0;
        for (Session session : sessionsOf(email).values()) {
            if (session.getId().equals(keep)) continue;
            store.deleteById(session.getId());
            ended++;
        }
        return ended;
    }

    /** Ends the session of this request, for example when its account was disabled. */
    void endCurrent(HttpSession session) {
        try {
            session.invalidate();
        } catch (IllegalStateException alreadyEnded) {
            // Ended already, for example by its own sign-out.
        }
    }

    public static String currentHandle(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        try {
            return session == null ? null : (String) session.getAttribute(HANDLE);
        } catch (IllegalStateException alreadyEnded) {
            return null;
        }
    }

    /** The account's live sessions. Also looks under the email as typed, for a session still waiting for two-step. */
    private Map<String, ? extends Session> sessionsOf(String email) {
        Map<String, Session> found = new LinkedHashMap<>();
        for (String name : new String[] {normal(email), email == null ? "" : email}) {
            if (name.isEmpty()) continue;
            store.findByPrincipalName(name).forEach((id, session) -> {
                if (!session.isExpired()) found.put(id, session);
            });
        }
        return found;
    }

    /**
     * Ends a session by id. The session of the request being answered is invalidated through the request, so it is
     * not written back when the request finishes; any other is deleted from the store.
     */
    private void end(String id) {
        HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
        HttpSession own = request == null ? null : request.getSession(false);
        if (own != null && id.equals(own.getId())) {
            endCurrent(own);
        } else {
            store.deleteById(id);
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
