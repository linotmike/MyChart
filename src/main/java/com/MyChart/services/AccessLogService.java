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

    /**
     * A security event that has no audited method behind it, such as a sign-in. It is written in its own transaction,
     * so a failed sign-in is kept even though nothing else is saved. {@code email} is the account the event is about,
     * as typed for a failed sign-in, and is cut to the column's length.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void security(AccessAction action, AccessOutcome outcome, String email, UUID resourceId) {
        String normal = email == null ? null : email.trim().toLowerCase(java.util.Locale.ROOT);
        if (normal != null && normal.length() > 254) normal = normal.substring(0, 254);
        var account = normal == null || normal.isEmpty() ? java.util.Optional.<com.MyChart.models.Account>empty()
                : accounts.findByEmail(normal);
        events.save(new AccessEvent(Instant.now(), action, outcome, account.map(a -> a.getId()).orElse(null),
                normal == null || normal.isEmpty() ? null : normal, account.map(a -> a.getRole().name()).orElse(null),
                null, resourceId, clientIp()));
    }

    /** One row of an investigation search, with the client IP that patients never see. */
    public record AuditRow(UUID id, Instant occurredAt, AccessAction action, AccessOutcome outcome, String actorEmail,
                           String actorRole, UUID patientId, UUID resourceId, String clientIp) {
        static AuditRow from(AccessEvent e) {
            return new AuditRow(e.getId(), e.getOccurredAt(), e.getAction(), e.getOutcome(), e.getActorEmail(),
                    e.getActorRole(), e.getPatientId(), e.getResourceId(), e.getClientIp());
        }
    }

    public record AuditFilter(Instant from, Instant to, String actorEmail, UUID patientId, AccessAction action,
                              AccessOutcome outcome) {}

    public static final int EXPORT_LIMIT = 50_000;

    /** Platform administrators investigate across the whole log. Each search is itself logged. */
    @com.MyChart.audit.Audited(value = AccessAction.AUDIT_SEARCH, patient = "#filter.patientId()")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public PageResponse<AuditRow> search(AuditFilter filter, int page, int size) {
        return PageResponse.from(query(filter, PageRequest.of(page, Math.min(Math.max(size, 1), 200))), AuditRow::from);
    }

    /** The same search as CSV, newest first, up to {@link #EXPORT_LIMIT} rows. The export is logged. */
    @com.MyChart.audit.Audited(value = AccessAction.AUDIT_EXPORT, patient = "#filter.patientId()")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public String exportCsv(AuditFilter filter) {
        StringBuilder csv = new StringBuilder("occurred_at,action,outcome,actor_email,actor_role,patient_id,resource_id,client_ip\n");
        for (AccessEvent e : query(filter, PageRequest.of(0, EXPORT_LIMIT)).getContent()) {
            csv.append(e.getOccurredAt()).append(',').append(e.getAction()).append(',').append(e.getOutcome()).append(',')
                    .append(cell(e.getActorEmail())).append(',').append(cell(e.getActorRole())).append(',')
                    .append(cell(e.getPatientId())).append(',').append(cell(e.getResourceId())).append(',')
                    .append(cell(e.getClientIp())).append('\n');
        }
        return csv.toString();
    }

    private org.springframework.data.domain.Page<AccessEvent> query(AuditFilter f, PageRequest page) {
        Instant from = f.from() == null ? Instant.EPOCH : f.from();
        Instant to = f.to() == null ? Instant.parse("9999-01-01T00:00:00Z") : f.to();
        String actor = f.actorEmail() == null || f.actorEmail().isBlank() ? null : f.actorEmail().trim().toLowerCase(java.util.Locale.ROOT);
        // Unused filters get a harmless typed value, never null.
        return events.search(from, to, actor == null, actor == null ? "" : actor,
                f.patientId() == null, f.patientId() == null ? new UUID(0, 0) : f.patientId(),
                f.action() == null, f.action() == null ? AccessAction.SIGN_IN : f.action(),
                f.outcome() == null, f.outcome() == null ? AccessOutcome.ALLOWED : f.outcome(), page);
    }

    /** A CSV cell, quoted when needed. A leading =, +, - or @ is prefixed so spreadsheets never run it as a formula. */
    static String cell(Object value) {
        if (value == null) return "";
        String text = value.toString();
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0) text = "'" + text;
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            text = "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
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
