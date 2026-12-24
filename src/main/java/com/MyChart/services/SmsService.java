package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.dto.PatientResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.Patient;
import com.MyChart.models.SmsKind;
import com.MyChart.models.SmsMessage;
import com.MyChart.models.SmsStatus;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.SmsMessageRepository;
import com.MyChart.sms.SmsGateway;
import com.MyChart.utils.EthiopianCalendar;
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
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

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
            queue(patient, SmsKind.NOTICE, amharic(patient)
                    ? "MyChart ኢትዮጵያ፦ የቀጠሮ ማስታወሻዎችና ማሳወቂያዎች በጽሑፍ መልዕክት ይደርስዎታል። ለማቆም በMyChart የግል መረጃ ገጽዎ የጽሑፍ ማሳወቂያዎችን ያጥፉ።"
                    : "MyChart Ethiopia: You will now get appointment reminders and alerts by text. "
                    + "To stop, turn off text alerts in your MyChart profile.", "optin:" + patientId + ":" + now.toEpochMilli());
        }
        return PatientResponse.from(patient);
    }

    /** The language for this patient's texts: "en" or "am". */
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    @Audited(value = AccessAction.LANGUAGE_UPDATE, patient = "#patientId")
    public PatientResponse setLanguage(UUID patientId, String language) {
        if (!"en".equals(language) && !"am".equals(language)) throw new BadRequestException("Choose en or am");
        Patient patient = patients.findById(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        patient.setPreferredLanguage(language);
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
        String body = amharic(patient) ? "MyChart ኢትዮጵያ፦ " + amharicHeadline(headline) + " ለማየት ወደ MyChart ይግቡ።"
                : "MyChart Ethiopia: " + headline + " Log in to MyChart to see it.";
        queue(patient, SmsKind.NOTICE, body, "notice:" + UUID.randomUUID());
    }

    private static final java.util.regex.Pattern RECEIPT =
            java.util.regex.Pattern.compile("We received your payment of ETB (\\S+)\\. Your receipt number is (\\S+)\\.");

    /** Amharic for the alerts patients get. Anything unknown is sent in English rather than not at all. */
    static String amharicHeadline(String headline) {
        var receipt = RECEIPT.matcher(headline);
        if (receipt.matches()) return "ክፍያዎ " + receipt.group(1) + " ብር ደርሶናል። የደረሰኝ ቁጥርዎ " + receipt.group(2) + " ነው።";
        return switch (headline) {
            case "Your care team sent you a message." -> "የሕክምና ቡድንዎ መልዕክት ልኮልዎታል።";
            case "Your doctor answered your refill request." -> "ሐኪምዎ የመድኃኒት እድሳት ጥያቄዎን መልሰዋል።";
            case "Your doctor released a new test result." -> "ሐኪምዎ አዲስ የምርመራ ውጤት ልከዋል።";
            case "A new bill is ready." -> "አዲስ ሂሳብ ተዘጋጅቷል።";
            default -> headline;
        };
    }

    private static boolean amharic(Patient patient) {
        return "am".equals(patient.getPreferredLanguage());
    }

    /** Queues a reminder for each booked visit in the next 24 hours, once per scheduled start time. */
    public int queueReminders() {
        Instant now = Instant.now();
        int queued = 0;
        for (Appointment appointment : appointments.remindable(now, now.plus(REMINDER_WINDOW))) {
            Instant start = appointment.getStartsAt();
            String key = "reminder:" + appointment.getId() + ":" + start.getEpochSecond() + ":" + start.getNano();
            if (outbox.existsByAppointmentIdAndAppointmentStartsAt(appointment.getId(), start)) continue;
            var when = appointment.getStartsAt().atZone(zone);
            String body = amharic(appointment.getPatient())
                    // Ethiopian calendar and clock, with the international time too, since both are in everyday use.
                    ? "MyChart ኢትዮጵያ፦ የቀጠሮ ማስታወሻ፦ " + EthiopianCalendar.amharicDate(when.toLocalDate()) + " "
                    + EthiopianCalendar.amharicTime(when.toLocalTime()) + " (በአውሮፓውያን አቆጣጠር " + CLOCK.format(when)
                    + ")። ለመሰረዝ ወይም ለማዛወር ወደ MyChart ይግቡ።"
                    : "MyChart Ethiopia: Reminder of your appointment on " + WHEN.format(when)
                    + " (Addis Ababa time). To cancel or reschedule, log in to MyChart.";
            outbox.save(new SmsMessage(appointment, body, key, now));
            queued++;
        }
        return queued;
    }

    /** Sends queued texts, oldest first. A failure is retried on a later run. */
    public int dispatch() {
        int sent = 0;
        for (SmsMessage message : outbox.findByStatusOrderByCreatedAtAsc(SmsStatus.QUEUED, PageRequest.of(0, 50))) {
            String ineligible = ineligibleReason(message, Instant.now());
            if (ineligible != null) {
                message.cancel(ineligible);
                logger.info("Text message {} cancelled: {}", message.getId(), ineligible);
                continue;
            }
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

    private String ineligibleReason(SmsMessage message, Instant now) {
        Patient patient = message.getPatient();
        if (!patient.textable()) return "Text alerts are no longer enabled for this patient";
        if (!message.getToPhone().equals(patient.getPhoneNumber())) return "The destination phone number changed";
        if (message.getKind() != SmsKind.APPOINTMENT_REMINDER) return null;
        if (message.getAppointmentId() == null || message.getAppointmentStartsAt() == null) {
            return "The reminder has no verified appointment snapshot";
        }
        Appointment appointment = appointments.findByIdAndPatient_Id(message.getAppointmentId(), patient.getId()).orElse(null);
        if (appointment == null || appointment.getStatus() != AppointmentStatus.SCHEDULED) {
            return "The appointment is no longer scheduled";
        }
        if (!appointment.getStartsAt().equals(message.getAppointmentStartsAt())) return "The appointment was rescheduled";
        if (!appointment.getStartsAt().isAfter(now)) return "The appointment already started";
        return null;
    }

    private void queue(Patient patient, SmsKind kind, String body, String dedupeKey) {
        outbox.save(new SmsMessage(patient, kind, body, dedupeKey, Instant.now()));
    }
}
