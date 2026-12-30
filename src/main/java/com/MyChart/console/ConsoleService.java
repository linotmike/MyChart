package com.MyChart.console;

import com.MyChart.dto.BillingDtos;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.frontdesk.OrganizationInvitationRepository;
import com.MyChart.frontdesk.PatientRegistration;
import com.MyChart.frontdesk.PatientRegistrationRepository;
import com.MyChart.models.AccessAction;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.PaymentMethod;
import com.MyChart.models.Provider;
import com.MyChart.organizations.OrganizationMember;
import com.MyChart.organizations.OrganizationMemberRepository;
import com.MyChart.organizations.OrganizationRole;
import com.MyChart.queue.QueueEntry;
import com.MyChart.queue.QueueStatus;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.ProviderAvailabilityRepository;
import com.MyChart.repositories.ProviderFacilityAffiliationRepository;
import com.MyChart.repositories.ProviderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The hospital administrator's console: today's activity, the staff and the registered patients of one organization.
 * Administrative figures only: nothing from patients' health records, and no record-opening activity of doctors.
 */
@Service
@Transactional(readOnly = true)
public class ConsoleService {
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    /** What an administrator may see of a colleague's activity: sign-ins and desk work, never clinical record access. */
    private static final Set<AccessAction> ADMIN_VISIBLE = EnumSet.of(AccessAction.SIGN_IN, AccessAction.SIGN_OUT,
            AccessAction.FRONT_DESK_PATIENT_REGISTER, AccessAction.FRONT_DESK_PATIENT_LINK, AccessAction.QUEUE_CHECK_IN,
            AccessAction.QUEUE_CALL, AccessAction.QUEUE_DONE, AccessAction.QUEUE_LEFT, AccessAction.COUNTER_PAYMENT_RECORD,
            AccessAction.ORGANIZATION_STAFF_INVITE, AccessAction.ORGANIZATION_DOCTOR_INVITE, AccessAction.ORGANIZATION_DOCTOR_ADD,
            AccessAction.ORGANIZATION_DOCTOR_REMOVE, AccessAction.ORGANIZATION_MEMBER_ADD, AccessAction.ORGANIZATION_MEMBER_ROLE,
            AccessAction.ORGANIZATION_MEMBER_REMOVE);

    private final ConsoleRepository console;
    private final OrganizationMemberRepository members;
    private final FacilityRepository facilities;
    private final ProviderFacilityAffiliationRepository affiliations;
    private final ProviderRepository providers;
    private final ProviderAvailabilityRepository availability;
    private final PatientRegistrationRepository registrations;
    private final OrganizationInvitationRepository invitations;

    public ConsoleService(ConsoleRepository console, OrganizationMemberRepository members, FacilityRepository facilities,
                          ProviderFacilityAffiliationRepository affiliations, ProviderRepository providers,
                          ProviderAvailabilityRepository availability, PatientRegistrationRepository registrations,
                          OrganizationInvitationRepository invitations) {
        this.console = console;
        this.members = members;
        this.facilities = facilities;
        this.affiliations = affiliations;
        this.providers = providers;
        this.availability = availability;
        this.registrations = registrations;
        this.invitations = invitations;
    }

    public record QueueToday(int waiting, int withDoctor, int seen, int left, Integer averageWaitMinutes, Integer longestWaitMinutes) {}
    public record DoctorToday(UUID id, String name, int seenToday, int withNow, int waitingForThem, boolean hasHours) {}
    public record MoneyToday(BigDecimal cash, BigDecimal card, BigDecimal online, BigDecimal total, long outstandingBills,
                             BigDecimal outstanding) {}
    public record PatientCounts(long registeredToday, long registeredThisWeek, long total) {}
    public record StaffCounts(int doctors, int frontDesk, int billing, int administrators, int pendingInvitations) {}
    public record Alert(String level, String text) {}
    public record Overview(LocalDate date, QueueToday queue, List<DoctorToday> doctors, MoneyToday money, PatientCounts patients,
                           StaffCounts staff, List<Alert> alerts) {}

    public record WeekWork(int seen, int checkIns, int payments, BigDecimal paymentsEtb) {}
    public record Employee(UUID memberId, UUID accountId, String name, String email, boolean doctor, OrganizationRole role,
                           boolean enabled, Instant addedAt, Instant lastSignInAt, List<String> facilities, Boolean hasHours,
                           WeekWork thisWeek) {}
    public record ActivityItem(Instant at, AccessAction action, String outcome) {}

    public record PatientRow(UUID id, String name, java.time.LocalDate dateOfBirth, String phoneNumber, String hospitalNumber,
                             Instant registeredAt, boolean hasMyChartAccount, long visits, Instant lastVisitAt, BigDecimal outstandingEtb) {}

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public Overview overview(UUID organizationId) {
        LocalDate today = LocalDate.now(ADDIS);
        Instant start = today.atStartOfDay(ADDIS).toInstant();
        Instant end = today.plusDays(1).atStartOfDay(ADDIS).toInstant();
        Instant weekStart = today.minusDays(6).atStartOfDay(ADDIS).toInstant();
        Instant now = Instant.now();

        List<QueueEntry> queue = console.queueOn(organizationId, today);
        int waiting = 0, withDoctor = 0, seen = 0, left = 0;
        long waitTotal = 0;
        int waitCount = 0;
        Integer longest = null;
        for (QueueEntry e : queue) {
            switch (e.getStatus()) {
                case WAITING -> {
                    waiting++;
                    int m = minutes(e.getCheckedInAt(), now);
                    longest = longest == null ? m : Math.max(longest, m);
                }
                case WITH_DOCTOR -> withDoctor++;
                case DONE -> seen++;
                case LEFT -> left++;
            }
            if (e.getCalledAt() != null) { waitTotal += minutes(e.getCheckedInAt(), e.getCalledAt()); waitCount++; }
        }
        QueueToday queueToday = new QueueToday(waiting, withDoctor, seen, left,
                waitCount == 0 ? null : (int) Math.round((double) waitTotal / waitCount), longest);

        List<DoctorToday> doctors = new ArrayList<>();
        List<Alert> alerts = new ArrayList<>();
        for (Provider doctor : doctorsOf(organizationId)) {
            boolean hours = !availability.findByProvider_IdOrderByDayOfWeekAscStartTimeAsc(doctor.getId()).isEmpty();
            int done = (int) queue.stream().filter(e -> e.getStatus() == QueueStatus.DONE && isDoctor(e.getProvider(), doctor)).count();
            int now2 = (int) queue.stream().filter(e -> e.getStatus() == QueueStatus.WITH_DOCTOR && isDoctor(e.getProvider(), doctor)).count();
            int forThem = (int) queue.stream().filter(e -> e.getStatus() == QueueStatus.WAITING && isDoctor(e.getRequestedProvider(), doctor)).count();
            doctors.add(new DoctorToday(doctor.getId(), doctor.getDisplayName(), done, now2, forThem, hours));
            if (!hours) alerts.add(new Alert("info", doctor.getDisplayName() + " has no working hours set, so appointments can't be booked with them."));
        }

        Map<PaymentMethod, Long> paid = new HashMap<>();
        for (Object[] row : console.paidByMethod(organizationId, start, end)) paid.put((PaymentMethod) row[0], ((Number) row[1]).longValue());
        long cash = paid.getOrDefault(PaymentMethod.CASH, 0L);
        long card = paid.getOrDefault(PaymentMethod.CARD, 0L);
        long all = paid.values().stream().mapToLong(Long::longValue).sum();
        Object[] due = console.outstanding(organizationId).get(0);
        MoneyToday money = new MoneyToday(BillingDtos.etb(cash), BillingDtos.etb(card), BillingDtos.etb(all - cash - card),
                BillingDtos.etb(all), ((Number) due[0]).longValue(), BillingDtos.etb(((Number) due[1]).longValue()));

        PatientCounts patients = new PatientCounts(console.registeredSince(organizationId, start),
                console.registeredSince(organizationId, weekStart), console.registeredSince(organizationId, Instant.EPOCH));

        List<OrganizationMember> staff = members.activeIn(organizationId);
        int pending = invitations.findPending(organizationId, now).size();
        StaffCounts counts = new StaffCounts(doctors.size(),
                (int) staff.stream().filter(m -> m.getRole() == OrganizationRole.FRONT_DESK).count(),
                (int) staff.stream().filter(m -> m.getRole() == OrganizationRole.BILLING).count(),
                (int) staff.stream().filter(m -> m.getRole() == OrganizationRole.ADMIN).count(), pending);

        if (longest != null && longest >= 60) alerts.add(0, new Alert("warning", "Someone has been waiting " + longest + " minutes."));
        if (doctors.isEmpty()) alerts.add(0, new Alert("warning", "No doctors work here in MyChart yet. Add them under Settings → Doctors."));
        if (counts.frontDesk() == 0 && counts.administrators() <= 1) {
            alerts.add(new Alert("info", "No front desk staff yet. Invite them under Settings → Members."));
        }
        if (pending > 0) alerts.add(new Alert("info", pending + (pending == 1 ? " invitation is" : " invitations are") + " waiting to be accepted."));
        return new Overview(today, queueToday, doctors, money, patients, counts, alerts);
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public List<Employee> employees(UUID organizationId) {
        Instant weekStart = LocalDate.now(ADDIS).minusDays(6).atStartOfDay(ADDIS).toInstant();
        List<OrganizationMember> staff = members.activeIn(organizationId);
        Map<UUID, Instant> lastSignIn = new HashMap<>();
        List<UUID> accounts = staff.stream().map(m -> m.getAccount().getId()).toList();
        if (!accounts.isEmpty()) {
            for (Object[] row : console.lastSignIns(accounts)) lastSignIn.put((UUID) row[0], (Instant) row[1]);
        }
        Map<UUID, Long> seen = toMap(console.seenByDoctorSince(organizationId, weekStart));
        Map<UUID, Long> checkIns = toMap(console.checkInsByStaffSince(organizationId, weekStart));
        Map<UUID, long[]> payments = new HashMap<>();
        for (Object[] row : console.counterPaymentsByStaffSince(organizationId, weekStart)) {
            if (row[0] != null) payments.put((UUID) row[0], new long[] {((Number) row[1]).longValue(), ((Number) row[2]).longValue()});
        }
        List<Facility> places = facilities.findByOrganization_IdOrderByNameAsc(organizationId);
        List<Employee> result = new ArrayList<>();
        for (OrganizationMember m : staff) {
            var account = m.getAccount();
            boolean doctor = account.getRole() == AccountRole.PROVIDER;
            Provider provider = doctor ? providers.findByAccount_Email(account.getEmail()).orElse(null) : null;
            List<String> where = provider == null ? List.of() : places.stream()
                    .filter(f -> affiliations.existsById(new com.MyChart.models.ProviderFacilityAffiliation.Key(provider.getId(), f.getId())))
                    .map(Facility::getName).toList();
            Boolean hours = provider == null ? null : !availability.findByProvider_IdOrderByDayOfWeekAscStartTimeAsc(provider.getId()).isEmpty();
            long[] paid = payments.getOrDefault(account.getId(), new long[2]);
            result.add(new Employee(m.getId(), account.getId(), provider == null ? null : provider.getDisplayName(), account.getEmail(),
                    doctor, m.getRole(), account.isEnabled(), m.getAddedAt(), lastSignIn.get(account.getId()), where, hours,
                    new WeekWork(provider == null ? 0 : seen.getOrDefault(provider.getId(), 0L).intValue(),
                            checkIns.getOrDefault(account.getId(), 0L).intValue(), (int) paid[0], BillingDtos.etb(paid[1]))));
        }
        result.sort(java.util.Comparator.comparing((Employee e) -> roleOrder(e.role(), e.doctor()))
                .thenComparing(e -> Objects.requireNonNullElse(e.name(), e.email()).toLowerCase(Locale.ROOT)));
        return result;
    }

    /** Sign-ins and desk work only: what doctors open in patients' records stays in the patients' own access logs. */
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public List<ActivityItem> activity(UUID organizationId, UUID memberId) {
        OrganizationMember member = members.findByIdAndOrganization_Id(memberId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found"));
        return console.activity(member.getAccount().getId(), ADMIN_VISIBLE, PageRequest.of(0, 50)).stream()
                .map(e -> new ActivityItem(e.getOccurredAt(), e.getAction(), e.getOutcome().name())).toList();
    }

    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @com.MyChart.audit.Audited(value = AccessAction.FRONT_DESK_PATIENT_SEARCH, resource = "#organizationId")
    public List<PatientRow> patients(UUID organizationId, String query) {
        String q = query == null ? "" : query.trim();
        String lower = q.toLowerCase(Locale.ROOT);
        String phone = "", nationalId = "";
        if (!q.isEmpty()) {
            try { phone = Objects.requireNonNullElse(com.MyChart.utils.PatientIdentifiers.phoneNumber(q), ""); } catch (RuntimeException e) { phone = ""; }
            try { nationalId = Objects.requireNonNullElse(com.MyChart.utils.PatientIdentifiers.nationalId(q), ""); } catch (RuntimeException e) { nationalId = ""; }
        }
        List<PatientRegistration> found = registrations.search(organizationId,
                lower.isEmpty() ? "" : "%" + lower.replace("%", "").replace("_", "") + "%", lower, phone, nationalId, PageRequest.of(0, 100));
        return found.stream().map(r -> {
            var p = r.getPatient();
            Object[] visits = console.visitsOf(organizationId, p.getId()).get(0);
            return new PatientRow(p.getId(), p.getGivenName() + " " + p.getFamilyName(), p.getDateOfBirth(), p.getPhoneNumber(),
                    r.getHospitalNumber(), r.getRegisteredAt(), p.getAccount() != null, ((Number) visits[0]).longValue(),
                    (Instant) visits[1], BillingDtos.etb(console.outstandingFor(organizationId, p.getId())));
        }).toList();
    }

    private List<Provider> doctorsOf(UUID organizationId) {
        Map<UUID, Provider> unique = new LinkedHashMap<>();
        for (Facility f : facilities.findByOrganization_IdOrderByNameAsc(organizationId)) {
            if (f.getStatus() != FacilityStatus.ACTIVE) continue;
            for (Provider p : affiliations.providersAt(f.getId())) unique.putIfAbsent(p.getId(), p);
        }
        return unique.values().stream().sorted(java.util.Comparator.comparing(Provider::getDisplayName)).toList();
    }

    private static boolean isDoctor(Provider candidate, Provider doctor) {
        return candidate != null && candidate.getId().equals(doctor.getId());
    }

    private static int minutes(Instant from, Instant to) {
        return (int) Math.max(0, Duration.between(from, to).toMinutes());
    }

    private static int roleOrder(OrganizationRole role, boolean doctor) {
        if (role == OrganizationRole.ADMIN) return 0;
        if (doctor) return 1;
        return switch (role) { case FRONT_DESK -> 2; case BILLING -> 3; default -> 4; };
    }

    private static Map<UUID, Long> toMap(List<Object[]> rows) {
        return rows.stream().filter(r -> r[0] != null)
                .collect(Collectors.toMap(r -> (UUID) r[0], r -> ((Number) r[1]).longValue(), Long::sum));
    }
}
