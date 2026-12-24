package com.MyChart.services;

import com.MyChart.dto.AccessEventResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.models.AccessAction;
import com.MyChart.models.AccessEvent;
import com.MyChart.models.AccessOutcome;
import com.MyChart.repositories.AccessEventRepository;
import com.MyChart.repositories.AccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.UUID;

@Service
public class AccessLogService {
    private final AccessEventRepository events;
    private final AccountRepository accounts;

    public AccessLogService(AccessEventRepository events, AccountRepository accounts) {
        this.events = events;
        this.accounts = accounts;
    }

    /** Required events commit with the authorized business operation, or neither commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AccessAction action, AccessOutcome outcome, UUID patientId, UUID resourceId) {
        write(action, outcome, patientId, resourceId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void denied(AccessAction action, UUID patientId, UUID resourceId) {
        write(action, AccessOutcome.DENIED, patientId, resourceId);
    }

    private void write(AccessAction action, AccessOutcome outcome, UUID patientId, UUID resourceId) {
        UUID actorId = null;
        String actorEmail = null;
        String actorRole = null;
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            actorEmail = authentication.getName();
            var account = accounts.findByEmail(actorEmail);
            if (account.isPresent()) {
                actorId = account.get().getId();
                actorRole = account.get().getRole().name();
            } else {
                actorRole = authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                        .filter(authority -> authority.startsWith("ROLE_")).map(authority -> authority.substring(5))
                        .findFirst().orElse(null);
            }
        }
        events.save(new AccessEvent(Instant.now(), action, outcome, actorId, actorEmail, actorRole,
                patientId, resourceId, clientIp()));
    }

    /** The patient's own view of who accessed their record. Reading the log is not itself logged. */
    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canViewAccessLog(#patientId)")
    public PageResponse<AccessEventResponse> forPatient(UUID patientId, int page, int size) {
        return PageResponse.from(events.findByPatientIdOrderByOccurredAtDesc(patientId, PageRequest.of(page, size)),
                AccessEventResponse::from);
    }

    private static String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return request.getRemoteAddr();
        }
        return null;
    }
}
