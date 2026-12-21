package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.dto.PatientResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Appointment;
import com.MyChart.models.Patient;
import com.MyChart.models.SmsKind;
import com.MyChart.models.SmsMessage;
import com.MyChart.models.SmsStatus;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.SmsMessageRepository;
import com.MyChart.sms.SmsGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Text messages through an outbox: a text is stored with the change it announces and sent by {@link #dispatch()}.
 * A failed send is retried up to {@link SmsMessage#MAX_ATTEMPTS} times.
 *
 * <p>Texts go only to patients who opted in themselves, and never contain health details: a text can be read
 * by anyone holding the phone.
 */
@Service
@Transactional
public class SmsService {
    static final Duration REMINDER_WINDOW = Duration.ofHours(24);
    private static final Logger logger = LoggerFactory.getLogger(SmsService.class);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM 'at' h:mm a", Locale.ENGLISH);

    private final SmsMessageRepository outbox;
    private final PatientRepository patients;
    private final AppointmentRepository appointments;
    private final SmsGateway gateway;
    private final ZoneId zone;

    public SmsService(SmsMessageRepository outbox, PatientRepository patients, AppointmentRepository appointments,
                      SmsGateway gateway, @Value("${mychart.scheduling.time-zone:Africa/Addis_Ababa}") String zone) {
        this.outbox = outbox;
        this.patients = patients;
        this.appointments = appointments;
        this.gateway = gateway;
        this.zone = ZoneId.of(zone);
    }

    /** Only the patient can agree to, or stop, texts to their phone. */
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    @Audited(value = AccessAction.SMS_PREFERENCE_UPDATE, patient = "#patientId")
    public PatientResponse setPreference(UUID patientId, boolean optIn) {
        Patient patient = patients.findById(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        if (optIn && patient.getPhoneNumber() == null) throw new BadRequestException("Add a mobile phone number first");
        boolean changed = optIn != patient.isSmsOptIn();
        Instant now = Instant.now();
        patient.setSmsOptIn(optIn, now);
        if (optIn && changed) {
            queue(patient, SmsKind.NOTICE, "MyChart Ethiopia: You will now get appointment reminders and alerts by text. "
                    + "To stop, turn off text alerts in your MyChart profile.", "optin:" + patientId + ":" + now.toEpochMilli());
        }
        return PatientResponse.from(patient);
    }

    public record SmsResponse(UUID id, SmsKind kind, String body, SmsStatus status, Instant createdAt, Instant sentAt) {
        static SmsResponse from(SmsMessage message) {
            return new SmsResponse(message.getId(), message.getKind(), message.getBody(), message.getStatus(),
                    message.getCreatedAt(), message.getSentAt());
        }
    }

    /** The texts sent to a patient, for the patient and their primary doctor. */
    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canViewAccessLog(#patientId)")
    @Audited(value = AccessAction.SMS_LIST, patient = "#patientId")
    public List<SmsResponse> history(UUID patientId) {
        return outbox.findTop50ByPatient_IdOrderByCreatedAtDesc(patientId).stream().map(SmsResponse::from).toList();
    }

    /** Queues a short alert, such as "You have a new message", if the patient agreed to texts. */
    public void notice(Patient patient, String headline) {
        if (!patient.textable()) return;
        queue(patient, SmsKind.NOTICE, "MyChart Ethiopia: " + headline + " Log in to MyChart to see it.", "notice:" + UUID.randomUUID());
    }

    /** Queues a reminder for each booked visit in the next 24 hours. Each visit is reminded once. */
    public int queueReminders() {
        Instant now = Instant.now();
        int queued = 0;
        for (Appointment appointment : appointments.remindable(now, now.plus(REMINDER_WINDOW))) {
            String key = "reminder:" + appointment.getId();
            if (outbox.existsByDedupeKey(key)) continue;
            queue(appointment.getPatient(), SmsKind.APPOINTMENT_REMINDER, "MyChart Ethiopia: Reminder of your appointment on "
                    + WHEN.format(appointment.getStartsAt().atZone(zone)) + " (Addis Ababa time). To cancel or reschedule, log in to MyChart.", key);
            queued++;
        }
        return queued;
    }

    /** Sends queued texts, oldest first. A failure is retried on a later run. */
    public int dispatch() {
        int sent = 0;
        for (SmsMessage message : outbox.findByStatusOrderByCreatedAtAsc(SmsStatus.QUEUED, PageRequest.of(0, 50))) {
            try {
                message.sent(gateway.send(message.getToPhone(), message.getBody()), Instant.now());
                sent++;
            } catch (SmsGateway.SmsException failure) {
                message.failedAttempt(failure.getMessage());
                logger.warn("Text message {} not sent (attempt {}): {}", message.getId(), message.getAttempts(), failure.getMessage());
            }
        }
        return sent;
    }

    private void queue(Patient patient, SmsKind kind, String body, String dedupeKey) {
        outbox.save(new SmsMessage(patient, kind, body, dedupeKey, Instant.now()));
    }
}
