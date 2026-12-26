package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentChange;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:clinical-access-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.yaml",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ClinicalAccessIntegrationTest {
    private static final String PASSWORD = "synthetic patient password";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private AppointmentRepository appointmentRepository;
    @Autowired private PatientRepository patientRepository;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    private Provider owner;
    private Provider other;
    private UUID patient;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"doctor_review_items", "invitations", "staff_assignments", "staff_memberships",
                "patient_provider_grants", "appointments", "encounters", "patients", "provider_time_off",
                "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        reset(mail);
        owner = provider("owner@example.test");
        other = provider("other@example.test");
        accounts.saveAndFlush(new Account("admin@example.test", hasher.hash(PASSWORD), AccountRole.PLATFORM_ADMIN));
        patient = UUID.fromString(json(post("/api/v1/patients"), "owner@example.test", "PROVIDER",
                Map.of("givenName", "Synthetic", "familyName", "Patient", "dateOfBirth", "1990-01-01"), 201)
                .get("id").asText());
    }

    @Test
    void unclaimedPatientsAreScopedAndOnlyTheirOwnerControlsSharing() throws Exception {
        read("/api/v1/patients", "owner@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.totalElements").value(1));
        read("/api/v1/patients", "other@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.totalElements").value(0));
        read("/api/v1/patients/" + patient, "other@example.test", "PROVIDER", 403);
        change(put(providerGrant()), "other@example.test", "PROVIDER", 403);
        change(put(providerGrant()), "owner@example.test", "PROVIDER", 204);
        read("/api/v1/patients/" + patient, "other@example.test", "PROVIDER", 200);
        json(post("/api/v1/patients/" + patient + "/encounters"), "other@example.test", "PROVIDER",
                Map.of("encounterAt", Instant.now().toString(), "visitType", "Synthetic visit", "status", "COMPLETED"), 201);
        change(delete("/api/v1/access/patients/" + patient + "/providers/" + owner.getId()),
                "owner@example.test", "PROVIDER", 409);
        change(delete(providerGrant()), "owner@example.test", "PROVIDER", 204);
        read("/api/v1/patients/" + patient + "/encounters", "other@example.test", "PROVIDER", 403);
        read("/api/v1/patients/" + patient, "admin@example.test", "PLATFORM_ADMIN", 403);
        jdbc.update("UPDATE accounts SET enabled = false WHERE email = 'owner@example.test'");
        // A disabled account is signed out on its next request.
        read("/api/v1/patients/" + patient, "owner@example.test", "PROVIDER", 401);
    }

    @Test
    void staffMembershipDoesNotGrantPatientAccessAndAssignmentsAreRevocable() throws Exception {
        String token = invite("/api/v1/invitations/staff", "staff@example.test");
        accept(token, "staff@example.test", PASSWORD, 204);
        UUID staff = accounts.findByEmail("staff@example.test").orElseThrow().getId();
        read("/api/v1/patients", "staff@example.test", "STAFF", 200)
                .andExpect(jsonPath("$.totalElements").value(0));
        read("/api/v1/patients/" + patient, "staff@example.test", "STAFF", 403);
        json(put("/api/v1/providers/" + owner.getId() + "/availability"), "staff@example.test", "STAFF",
                Map.of("windows", java.util.List.of()), 200);
        json(put("/api/v1/providers/" + other.getId() + "/availability"), "staff@example.test", "STAFF",
                Map.of("windows", java.util.List.of()), 403);
        String assignment = "/api/v1/access/patients/" + patient + "/staff/" + staff;
        change(put(assignment), "other@example.test", "PROVIDER", 403);
        change(put(assignment), "owner@example.test", "PROVIDER", 204);
        read("/api/v1/patients/" + patient, "staff@example.test", "STAFF", 200);
        change(put(providerGrant()), "owner@example.test", "PROVIDER", 204);
        String secondMembership = invite("/api/v1/invitations/staff", "staff@example.test", "other@example.test");
        accept(secondMembership, "staff@example.test", PASSWORD, 204);
        read("/api/v1/access/patients/" + patient + "/booking-providers", "staff@example.test", "STAFF", 200)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(owner.getId().toString()));
        json(post("/api/v1/patients/" + patient + "/encounters"), "staff@example.test", "STAFF",
                Map.of("encounterAt", Instant.now().toString(), "visitType", "Synthetic visit", "status", "COMPLETED"), 403);
        change(delete(assignment), "owner@example.test", "PROVIDER", 204);
        read("/api/v1/patients/" + patient, "staff@example.test", "STAFF", 403);
        change(put(assignment), "owner@example.test", "PROVIDER", 204);
        change(delete("/api/v1/access/staff/" + staff), "owner@example.test", "PROVIDER", 204);
        read("/api/v1/providers/" + owner.getId() + "/availability", "staff@example.test", "STAFF", 403);
        read("/api/v1/patients/" + patient, "staff@example.test", "STAFF", 403);
    }

    @Test
    void removingAdditionalProviderAlsoRevokesTheirStaffAssignments() throws Exception {
        change(put(providerGrant()), "owner@example.test", "PROVIDER", 204);
        String token = invite("/api/v1/invitations/staff", "shared-staff@example.test", "other@example.test");
        accept(token, "shared-staff@example.test", PASSWORD, 204);
        UUID staff = accounts.findByEmail("shared-staff@example.test").orElseThrow().getId();
        change(put("/api/v1/access/patients/" + patient + "/staff/" + staff), "other@example.test", "PROVIDER", 204);
        read("/api/v1/patients/" + patient, "shared-staff@example.test", "STAFF", 200);
        change(delete(providerGrant()), "owner@example.test", "PROVIDER", 204);
        read("/api/v1/patients/" + patient, "shared-staff@example.test", "STAFF", 403);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM staff_assignments", Integer.class));
    }

    @Test
    void patientInvitationsAreHashedRecipientBoundSingleUseAndDoNotExposeClinicalDetails() throws Exception {
        Instant before = Instant.now();
        String token = invite("/api/v1/invitations/patients/" + patient, "patient@example.test");
        String hash = jdbc.queryForObject("SELECT token_hash FROM invitations", String.class);
        assertEquals(InvitationTokens.hash(token), hash);
        assertNotEquals(token, hash);
        Instant expiry = jdbc.queryForObject("SELECT expires_at FROM invitations",
                (rs, row) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant());
        assertTrue(expiry.isAfter(before.plusSeconds(48 * 3600 - 1)));
        assertTrue(expiry.isBefore(Instant.now().plusSeconds(48 * 3600 + 1)));
        accept(token, "wrong@example.test", PASSWORD, 400);
        assertFalse(accounts.findByEmail("wrong@example.test").isPresent());
        accept(token, "patient@example.test", PASSWORD, 204);
        accept(token, "patient@example.test", PASSWORD, 400);
        read("/api/v1/patients", "patient@example.test", "PATIENT", 200)
                .andExpect(jsonPath("$.totalElements").value(1));
        read("/api/v1/providers/" + owner.getId() + "/appointments", "patient@example.test", "PATIENT", 403);
        json(post("/api/v1/patients"), "patient@example.test", "PATIENT",
                Map.of("givenName", "Another", "familyName", "Patient", "dateOfBirth", "1990-01-01"), 403);
        UUID unrelated = UUID.fromString(json(post("/api/v1/patients"), "other@example.test", "PROVIDER",
                Map.of("givenName", "Another", "familyName", "Patient", "dateOfBirth", "1990-01-01"), 201)
                .get("id").asText());
        read("/api/v1/patients/" + unrelated, "patient@example.test", "PATIENT", 403);
    }

    @Test
    void expiredRevokedAndFailedEmailsCannotCreateAccounts() throws Exception {
        String old = invite("/api/v1/invitations/patients/" + patient, "old@example.test");
        String current = invite("/api/v1/invitations/patients/" + patient, "new@example.test");
        accept(old, "old@example.test", PASSWORD, 400);
        jdbc.update("UPDATE invitations SET expires_at = ? WHERE token_hash = ?",
                Instant.now().minusSeconds(1), InvitationTokens.hash(current));
        accept(current, "new@example.test", PASSWORD, 400);
        doThrow(new MailSendException("Synthetic SMTP failure")).when(mail).send(any(SimpleMailMessage.class));
        json(post("/api/v1/invitations/staff"), "owner@example.test", "PROVIDER",
                Map.of("email", "failed@example.test"), 503);
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM invitations WHERE email = 'failed@example.test' AND revoked_at IS NOT NULL", Integer.class));
        assertEquals(3, accounts.count());
    }

    @Test
    void existingAccountsNeedTheirCurrentPasswordAndCannotChangeRolesOrMergePatients() throws Exception {
        Account existing = accounts.saveAndFlush(new Account("existing@example.test", hasher.hash(PASSWORD), AccountRole.STAFF));
        String token = invite("/api/v1/invitations/staff", "existing@example.test");
        accept(token, "existing@example.test", "incorrect synthetic password", 400);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM staff_memberships", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM invitations WHERE used_at IS NOT NULL", Integer.class));
        accept(token, "existing@example.test", PASSWORD, 204);
        assertTrue(hasher.matches(PASSWORD, accounts.findById(existing.getId()).orElseThrow().getPasswordHash()));
        json(post("/api/v1/invitations/patients/" + patient), "owner@example.test", "PROVIDER",
                Map.of("email", "existing@example.test"), 409);
        String patientToken = invite("/api/v1/invitations/patients/" + patient, "new-patient@example.test");
        json(post("/api/v1/invitations/accept"), "existing@example.test", "STAFF",
                Map.of("token", patientToken, "email", "new-patient@example.test", "password", PASSWORD), 403);
        assertFalse(accounts.findByEmail("new-patient@example.test").isPresent());
        // A database failure must roll back the newly created account and token consumption together.
        jdbc.execute("ALTER TABLE patients ADD CONSTRAINT test_no_link CHECK (account_id IS NULL)");
        try {
            assertThrows(jakarta.servlet.ServletException.class,
                    () -> accept(patientToken, "new-patient@example.test", PASSWORD, 204));
            assertFalse(accounts.findByEmail("new-patient@example.test").isPresent());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM invitations WHERE email = 'new-patient@example.test' AND used_at IS NOT NULL", Integer.class));
        } finally {
            jdbc.execute("ALTER TABLE patients DROP CONSTRAINT test_no_link");
        }
        accept(patientToken, "new-patient@example.test", PASSWORD, 204);
    }

    @Test
    void bookingAndReschedulingFollowTheActualProviderAssignmentAndRejectCollisions() throws Exception {
        String token = invite("/api/v1/invitations/staff", "staff@example.test");
        accept(token, "staff@example.test", PASSWORD, 204);
        UUID staff = accounts.findByEmail("staff@example.test").orElseThrow().getId();
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(7);
        json(put("/api/v1/providers/" + owner.getId() + "/availability"), "staff@example.test", "STAFF",
                Map.of("windows", java.util.List.of(Map.of("dayOfWeek", date.getDayOfWeek().name(),
                        "startTime", "09:00", "endTime", "11:00"))), 200);
        Instant first = date.atTime(9, 0).atZone(ZoneId.of("Africa/Addis_Ababa")).toInstant();
        String path = "/api/v1/patients/" + patient + "/appointments";
        Map<String, Object> booking = Map.of("providerId", owner.getId(), "startsAt", first);
        json(post(path), "staff@example.test", "STAFF", booking, 403);
        change(put("/api/v1/access/patients/" + patient + "/staff/" + staff), "owner@example.test", "PROVIDER", 204);
        String id = json(post(path), "staff@example.test", "STAFF", booking, 201).get("id").asText();
        String collision = json(post(path), "owner@example.test", "PROVIDER",
                Map.of("providerId", owner.getId(), "startsAt", first.plusSeconds(1800)), 201).get("id").asText();
        json(post(path + "/" + id + "/reschedule"), "staff@example.test", "STAFF",
                Map.of("startsAt", first.plusSeconds(1800)), 409);
        json(post(path + "/" + id + "/reschedule"), "staff@example.test", "STAFF",
                Map.of("startsAt", first.plusSeconds(3600)), 200);
        Appointment moved = appointmentRepository.findById(UUID.fromString(id)).orElseThrow();
        assertEquals(AppointmentChange.RESCHEDULED, moved.getLastChange());
        Instant changedAt = moved.getLastChangedAt();
        json(post(path + "/" + id + "/reschedule"), "staff@example.test", "STAFF",
                Map.of("startsAt", first.plusSeconds(3600)), 200);
        assertEquals(changedAt, appointmentRepository.findById(UUID.fromString(id)).orElseThrow().getLastChangedAt());
        change(put(providerGrant()), "owner@example.test", "PROVIDER", 204);
        change(post(path + "/" + id + "/cancel"), "other@example.test", "PROVIDER", 403);
        change(delete("/api/v1/access/patients/" + patient + "/staff/" + staff), "owner@example.test", "PROVIDER", 204);
        json(post(path + "/" + id + "/reschedule"), "staff@example.test", "STAFF",
                Map.of("startsAt", first), 403);
        change(post(path + "/" + id + "/cancel"), "owner@example.test", "PROVIDER", 200);
        assertEquals(AppointmentChange.CANCELLED, appointmentRepository.findById(UUID.fromString(id)).orElseThrow().getLastChange());
        json(post(path + "/" + id + "/reschedule"), "owner@example.test", "PROVIDER", Map.of("startsAt", first), 400);
        jdbc.update("UPDATE appointments SET starts_at = ? WHERE id = ?", Instant.now().minusSeconds(60), UUID.fromString(collision));
        json(post(path + "/" + collision + "/reschedule"), "owner@example.test", "PROVIDER", Map.of("startsAt", first), 400);
    }

    @Test
    void dashboardUsesAddisDaysAndBoundedWindowsWithoutUnrelatedRecords() throws Exception {
        ZoneId zone = ZoneId.of("Africa/Addis_Ababa");
        LocalDate today = LocalDate.now(zone);
        seedAppointment(patient, owner, today.atTime(9, 0).atZone(zone).toInstant());
        seedAppointment(patient, owner, today.plusDays(2).atStartOfDay(zone).toInstant());
        seedAppointment(patient, owner, today.plusDays(30).atTime(23, 30).atZone(zone).toInstant());
        seedAppointment(patient, owner, today.plusDays(31).atStartOfDay(zone).toInstant());
        Appointment recent = seedAppointment(patient, owner, Instant.now().minusSeconds(100));
        recent.setStatus(AppointmentStatus.CANCELLED);
        recent.markChanged(AppointmentChange.CANCELLED, Instant.now().minusSeconds(6 * 86400));
        appointmentRepository.saveAndFlush(recent);
        Appointment old = seedAppointment(patient, owner, Instant.now().minusSeconds(200));
        old.setStatus(AppointmentStatus.CANCELLED);
        old.markChanged(AppointmentChange.CANCELLED, Instant.now().minusSeconds(8 * 86400));
        appointmentRepository.saveAndFlush(old);
        UUID unrelated = UUID.fromString(json(post("/api/v1/patients"), "other@example.test", "PROVIDER",
                Map.of("givenName", "Hidden", "familyName", "Patient", "dateOfBirth", "1990-01-01"), 201).get("id").asText());
        seedAppointment(unrelated, owner, today.atTime(10, 0).atZone(zone).toInstant());
        String path = "/api/v1/dashboard/providers/" + owner.getId();
        read(path, "owner@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.date").value(today.toString()))
                .andExpect(jsonPath("$.timeZone").value(zone.getId()))
                .andExpect(jsonPath("$.today.length()").value(1))
                .andExpect(jsonPath("$.upcoming.length()").value(2))
                .andExpect(jsonPath("$.recentChanges.length()").value(1))
                .andExpect(jsonPath("$.recentChanges[0].lastChange").value("CANCELLED"));
        read(path, "other@example.test", "PROVIDER", 403);
        read(path, "admin@example.test", "PLATFORM_ADMIN", 403);
        accounts.saveAndFlush(new Account("patient@example.test", hasher.hash(PASSWORD), AccountRole.PATIENT));
        read(path, "patient@example.test", "PATIENT", 403);
    }

    @Test
    void reviewQueueIsPriorityOrderedAndOnlyAssignedStaffCanResolveIt() throws Exception {
        accept(invite("/api/v1/invitations/staff", "staff@example.test"), "staff@example.test", PASSWORD, 204);
        UUID staff = accounts.findByEmail("staff@example.test").orElseThrow().getId();
        String queue = "/api/v1/dashboard/providers/" + owner.getId() + "/review-items";
        String create = "/api/v1/dashboard/providers/" + owner.getId() + "/patients/" + patient + "/review-items";
        String normal = json(post(create), "owner@example.test", "PROVIDER",
                Map.of("priority", "NORMAL", "summary", "Routine follow-up"), 201).get("id").asText();
        read(queue, "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(0));
        json(post(create), "staff@example.test", "STAFF", Map.of("priority", "HIGH", "summary", "Please review"), 403);
        change(put("/api/v1/access/patients/" + patient + "/staff/" + staff), "owner@example.test", "PROVIDER", 204);
        String high = json(post(create), "staff@example.test", "STAFF",
                Map.of("priority", "HIGH", "summary", "Please review", "details", "Synthetic context",
                        "createdBy", "admin@example.test"), 201).get("id").asText();
        read(queue + "?size=1", "owner@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(high))
                .andExpect(jsonPath("$.content[0].createdBy").value("staff@example.test"));
        read(queue + "?highOnly=true", "owner@example.test", "PROVIDER", 200).andExpect(jsonPath("$.totalElements").value(1));
        json(post("/api/v1/dashboard/review-items/" + high + "/review"), "staff@example.test", "STAFF", Map.of(), 200);
        read(queue + "?reviewed=true", "owner@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.content[0].reviewedBy").value("staff@example.test"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'REVIEW_ITEM_COMPLETE' AND resource_id = ? AND patient_id = ?",
                Integer.class, UUID.fromString(high), patient));
        change(post("/api/v1/dashboard/review-items/" + high + "/review"), "owner@example.test", "PROVIDER", 409);
        change(delete("/api/v1/access/patients/" + patient + "/staff/" + staff), "owner@example.test", "PROVIDER", 204);
        read(queue + "?reviewed=true", "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(0));
        change(post("/api/v1/dashboard/review-items/" + normal + "/review"), "staff@example.test", "STAFF", 403);
        change(post("/api/v1/dashboard/review-items/" + normal + "/review"), "owner@example.test", "PROVIDER", 200);
        read(queue + "?size=0", "owner@example.test", "PROVIDER", 400);
        read(queue + "?page=-1", "owner@example.test", "PROVIDER", 400);
        json(post(create), "owner@example.test", "PROVIDER", Map.of("priority", "HIGH", "summary", "x".repeat(241)), 400);
    }

    @Test
    void multipleDoctorMembershipsDoNotSharePatientFiltersOrReviewQueues() throws Exception {
        accept(invite("/api/v1/invitations/staff", "staff@example.test"), "staff@example.test", PASSWORD, 204);
        accept(invite("/api/v1/invitations/staff", "staff@example.test", "other@example.test"), "staff@example.test", PASSWORD, 204);
        UUID staff = accounts.findByEmail("staff@example.test").orElseThrow().getId();
        change(put(providerGrant()), "owner@example.test", "PROVIDER", 204);
        change(put("/api/v1/access/patients/" + patient + "/staff/" + staff), "owner@example.test", "PROVIDER", 204);
        String base = "/api/v1/dashboard/providers/" + other.getId();
        String create = base + "/patients/" + patient + "/review-items";
        String item = json(post(create), "other@example.test", "PROVIDER",
                Map.of("priority", "HIGH", "summary", "Other doctor review"), 201).get("id").asText();
        seedAppointment(patient, other, Instant.now().plusSeconds(5 * 86400));
        read(base, "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.upcoming.length()").value(0));
        read(base + "/review-items", "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(0));
        read("/api/v1/patients?providerId=" + other.getId(), "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(0));
        change(post("/api/v1/dashboard/review-items/" + item + "/review"), "staff@example.test", "STAFF", 403);
        Appointment wrong = seedAppointment(patient, owner, Instant.now().plusSeconds(86400));
        json(post(create), "other@example.test", "PROVIDER",
                Map.of("priority", "HIGH", "summary", "Wrong appointment", "appointmentId", wrong.getId()), 400);
        change(put("/api/v1/access/patients/" + patient + "/staff/" + staff), "other@example.test", "PROVIDER", 204);
        read(base, "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.upcoming.length()").value(1));
        read(base + "/review-items", "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(1));
        read("/api/v1/patients?providerId=" + other.getId(), "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(1));
        change(delete(providerGrant()), "owner@example.test", "PROVIDER", 204);
        read(base + "/review-items", "other@example.test", "PROVIDER", 200).andExpect(jsonPath("$.totalElements").value(0));
        read("/api/v1/patients?providerId=" + other.getId(), "staff@example.test", "STAFF", 200).andExpect(jsonPath("$.totalElements").value(0));
        change(post("/api/v1/dashboard/review-items/" + item + "/review"), "other@example.test", "PROVIDER", 403);
    }

    @Test
    void patientSearchFindsRecordsBeyondTheFirstPageWithoutCrossingClinicBoundaries() throws Exception {
        for (int i = 0; i < 10; i++) {
            json(post("/api/v1/patients"), "owner@example.test", "PROVIDER",
                    Map.of("givenName", "Synthetic", "familyName", String.format("Alpha%02d", i), "dateOfBirth", "1990-01-01"), 201);
        }
        String target = json(post("/api/v1/patients"), "owner@example.test", "PROVIDER",
                Map.of("givenName", "Target", "familyName", "Zulu", "dateOfBirth", "1990-01-01",
                        "nationalId", "123456789012", "phoneNumber", "0911234567"), 201).get("id").asText();
        json(post("/api/v1/patients"), "other@example.test", "PROVIDER",
                Map.of("givenName", "Target", "familyName", "Zulu", "dateOfBirth", "1990-01-01"), 201);
        read("/api/v1/patients?size=10", "owner@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.content.length()").value(10));
        read("/api/v1/patients?page=1&size=10", "owner@example.test", "PROVIDER", 200)
                .andExpect(jsonPath("$.content[1].id").value(target));
        for (String query : new String[] {"Target-Zulu", "1234 5678 9012", "0911-234-567"}) {
            mvc.perform(get("/api/v1/patients").param("q", query).with(user("owner@example.test").roles("PROVIDER")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].id").value(target));
        }
        read("/api/v1/patients/" + target, "owner@example.test", "PROVIDER", 200);
        read("/api/v1/patients/" + target, "other@example.test", "PROVIDER", 403);
        read("/api/v1/patients?providerId=" + other.getId(), "owner@example.test", "PROVIDER", 403);
        mvc.perform(get("/api/v1/patients").param("q", "x".repeat(121)).with(user("owner@example.test").roles("PROVIDER")))
                .andExpect(status().isBadRequest());
    }

    private Appointment seedAppointment(UUID patientId, Provider provider, Instant start) {
        Appointment appointment = new Appointment();
        appointment.setPatient(patientRepository.findById(patientId).orElseThrow());
        appointment.setProvider(provider);
        appointment.setStartsAt(start);
        appointment.setEndsAt(start.plusSeconds(1800));
        return appointmentRepository.saveAndFlush(appointment);
    }

    private Provider provider(String email) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash(PASSWORD), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(email);
        provider.setAccount(account);
        return providers.saveAndFlush(provider);
    }

    private String providerGrant() {
        return "/api/v1/access/patients/" + patient + "/providers/" + other.getId();
    }

    private org.springframework.test.web.servlet.ResultActions read(String path, String email, String role, int code) throws Exception {
        return mvc.perform(get(path).with(user(email).roles(role))).andExpect(status().is(code));
    }

    private void change(MockHttpServletRequestBuilder request, String email, String role, int code) throws Exception {
        mvc.perform(request.with(user(email).roles(role)).with(csrf())).andExpect(status().is(code));
    }

    private JsonNode json(MockHttpServletRequestBuilder request, String email, String role, Object body, int code) throws Exception {
        if (email != null) request.with(user(email).roles(role));
        String response = mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body))).andExpect(status().is(code))
                .andReturn().getResponse().getContentAsString();
        return response.isBlank() ? mapper.nullNode() : mapper.readTree(response);
    }

    private String invite(String path, String recipient) throws Exception {
        return invite(path, recipient, "owner@example.test");
    }

    private String invite(String path, String recipient, String providerEmail) throws Exception {
        JsonNode response = json(post(path), providerEmail, "PROVIDER", Map.of("email", recipient), 201);
        assertEquals(java.util.Set.of("id", "expiresAt", "deliveryStatus"),
                mapper.convertValue(response, Map.class).keySet());
        var captured = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(captured.capture());
        clearInvocations(mail);
        assertArrayEquals(new String[] {recipient}, captured.getValue().getTo());
        String body = captured.getValue().getText();
        assertNotNull(body);
        assertFalse(body.contains(patient.toString()));
        assertFalse(body.contains("Synthetic Patient"));
        var match = Pattern.compile("#invite=([A-Za-z0-9_-]{43})").matcher(body);
        assertTrue(match.find());
        String token = match.group(1);
        assertFalse(match.find());
        return token;
    }

    private void accept(String token, String email, String password, int code) throws Exception {
        json(post("/api/v1/invitations/accept"), null, null,
                Map.of("token", token, "email", email, "password", password), code);
    }
}
