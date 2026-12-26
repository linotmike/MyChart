package com.MyChart.sessions;

import com.MyChart.exceptions.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Where the signed-in person is signed in, and ending those sessions. */
@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/auth/sessions")
public class SessionController {
    private final SessionDirectory directory;
    private final com.MyChart.services.AccessLogService log;

    public SessionController(SessionDirectory directory, com.MyChart.services.AccessLogService log) {
        this.directory = directory;
        this.log = log;
    }

    @GetMapping
    public List<SessionDirectory.SessionView> list(Authentication authentication, HttpServletRequest request) {
        return directory.sessionsOf(authentication.getName(), request);
    }

    /** Ends another session. To end this one, sign out. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(@PathVariable String id, Authentication authentication, HttpServletRequest request) {
        if (id.equals(SessionDirectory.currentHandle(request)) || !directory.end(authentication.getName(), id)) {
            throw new ResourceNotFoundException("Session not found");
        }
        log.security(com.MyChart.models.AccessAction.SESSION_END, com.MyChart.models.AccessOutcome.ALLOWED, authentication.getName(), null);
    }

    @PostMapping("/end-others")
    public Map<String, Integer> endOthers(Authentication authentication, HttpServletRequest request) {
        int ended = directory.endAll(authentication.getName(), SessionDirectory.currentHandle(request));
        log.security(com.MyChart.models.AccessAction.SESSION_END_OTHERS, com.MyChart.models.AccessOutcome.ALLOWED, authentication.getName(), null);
        return Map.of("ended", ended);
    }
}
