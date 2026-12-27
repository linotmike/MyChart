package com.MyChart.testlab;

import com.MyChart.audit.Audited;
import com.MyChart.config.SyntheticClinicFactory;
import com.MyChart.dto.FacilityRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.models.*;
import com.MyChart.organizations.OrganizationRole;
import com.MyChart.organizations.OrganizationService;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.services.AccessLogService;
import com.MyChart.services.FacilityService;
import com.MyChart.sessions.SessionDirectory;
import com.MyChart.twostep.SecretBox;
import com.MyChart.utils.PasswordHasher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
@Profile("staging & !prod & !local")
@ConditionalOnProperty(name = "mychart.test-lab.enabled", havingValue = "true")
@PreAuthorize("hasRole('PLATFORM_ADMIN') && @clinicalAccess.currentAccount().enabled")
public class TestLabService {
    public record TestAccount(String label, String email) {}
    public record Summary(int generation, Instant createdAt, UUID providerId, UUID patientId, UUID facilityId,
                          List<TestAccount> accounts) {}
    public record Credentials(int generation, String password, List<TestAccount> accounts) {}
    private static final String CONFIRMATION = "RETIRE AND RECREATE";
    private static final List<String> LABELS = List.of("Doctor", "Clinic staff", "Patient", "Front desk");
    private static final SecureRandom RANDOM = new SecureRandom();
    private final TestLabRepository states;
    private final AccountRepository accounts;
    private final SyntheticClinicFactory factory;
    private final FacilityService facilities;
    private final OrganizationService organizations;
    private final SecretBox secrets;
    private final PasswordHasher hasher;
    private final AccessLogService audit;
    private final SessionDirectory sessions;

    public TestLabService(TestLabRepository states, AccountRepository accounts, SyntheticClinicFactory factory,
                          FacilityService facilities, OrganizationService organizations, SecretBox secrets,
                          PasswordHasher hasher, AccessLogService audit, SessionDirectory sessions) {
        this.states = states;
        this.accounts = accounts;
        this.factory = factory;
        this.facilities = facilities;
        this.organizations = organizations;
        this.secrets = secrets;
        this.hasher = hasher;
        this.audit = audit;
        this.sessions = sessions;
    }

    @Transactional(readOnly = true)
    public Summary status() {
        return summary(states.findById(1).orElseThrow(() -> new IllegalStateException("Test Lab state is missing")));
    }

    @Transactional
    public Summary initialize() {
        var state = locked();
        if (state.generation() == 0) {
            create(state);
            audit.record(AccessAction.TEST_LAB_INITIALIZE, AccessOutcome.ALLOWED, null, state.patientId());
        }
        return summary(state);
    }

    @Transactional
    @Audited(AccessAction.TEST_LAB_CREDENTIALS)
    public Credentials credentials(int generation) {
        var state = locked();
        requireGeneration(state, generation);
        if (state.generation() == 0) throw new BadRequestException("Create a sample clinic first");
        return new Credentials(state.generation(), secrets.open(state.passwordCiphertext()), testAccounts(state));
    }

    @Transactional
    @Audited(value = AccessAction.TEST_LAB_RESET, resource = "#result?.patientId()")
    public Summary reset(int generation, String confirmation) {
        if (!CONFIRMATION.equals(confirmation)) throw new BadRequestException("Type " + CONFIRMATION + " to confirm");
        var state = locked();
        requireGeneration(state, generation);
        if (state.generation() != 0) retire(state);
        create(state);
        return summary(state);
    }

    private void retire(TestLabState state) {
        List<String> retiredEmails = new ArrayList<>();
        for (UUID id : state.accountIds()) {
            var account = account(id);
            if (account.getRole() == AccountRole.PLATFORM_ADMIN) {
                throw new IllegalStateException("Test Lab cannot retire a platform administrator");
            }
            account.disable();
            retiredEmails.add(account.getEmail());
        }
        facilities.setStatus(state.facilityId(), FacilityStatus.SUSPENDED);
        organizations.setStatus(state.organizationId(), FacilityStatus.SUSPENDED);
        audit.record(AccessAction.TEST_LAB_RETIRE, AccessOutcome.ALLOWED, null, state.patientId());
        // A failed reset must not sign anyone out or change the current fixture.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                retiredEmails.forEach(email -> sessions.endAll(email, null));
            }
        });
    }

    private void create(TestLabState state) {
        int generation = Math.addExact(state.generation(), 1);
        String label = "Synthetic clinic " + generation;
        String domain = UUID.randomUUID() + ".testlab.example.test";
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var facility = facilities.create(new FacilityRequest(label, FacilityType.CLINIC, FacilityOwnership.PRIVATE,
                "Addis Ababa", "Addis Ababa", null, null, null, null, null, null));
        var clinic = factory.create(new SyntheticClinicFactory.Specification("doctor@" + domain, "staff@" + domain,
                "patient@" + domain, password, label, facility.organizationId(), facility.id()));
        var frontDesk = accounts.saveAndFlush(new Account("frontdesk@" + domain, hasher.hash(password), AccountRole.STAFF));
        organizations.addMember(facility.organizationId(),
                new OrganizationService.MemberRequest(frontDesk.getEmail(), OrganizationRole.FRONT_DESK));
        List<UUID> ids = new ArrayList<>(clinic.accountIds());
        ids.add(frontDesk.getId());
        state.replace(generation, clinic.providerId(), clinic.patientId(), facility.id(), facility.organizationId(),
                ids, secrets.seal(password));
    }

    private TestLabState locked() {
        return states.lockState().orElseThrow(() -> new IllegalStateException("Test Lab state is missing"));
    }

    private void requireGeneration(TestLabState state, int generation) {
        if (state.generation() != generation) {
            throw new ConflictException("The sample clinic changed. Refresh the Test Lab before continuing.");
        }
    }

    private Account account(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new IllegalStateException("A tracked Test Lab account is missing"));
    }

    private List<TestAccount> testAccounts(TestLabState state) {
        List<TestAccount> result = new ArrayList<>();
        List<UUID> ids = state.accountIds();
        for (int i = 0; i < ids.size(); i++) result.add(new TestAccount(LABELS.get(i), account(ids.get(i)).getEmail()));
        return List.copyOf(result);
    }

    private Summary summary(TestLabState state) {
        return new Summary(state.generation(), state.createdAt(), state.providerId(), state.patientId(),
                state.facilityId(), testAccounts(state));
    }
}
