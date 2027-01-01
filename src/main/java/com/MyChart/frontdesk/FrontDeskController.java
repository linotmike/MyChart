package com.MyChart.frontdesk;

import com.MyChart.dto.AcceptInvitationRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@Validated
public class FrontDeskController {
    private final FrontDeskService desk;
    private final StaffInvitationService invitations;

    private final PatientInvitationService patientInvitations;

    public FrontDeskController(FrontDeskService desk, StaffInvitationService invitations, PatientInvitationService patientInvitations) {
        this.desk = desk;
        this.invitations = invitations;
        this.patientInvitations = patientInvitations;
    }

    public record HospitalNumberRequest(@Size(max = 40) String hospitalNumber) {}

    @GetMapping("/api/v1/front-desk/{organizationId}")
    public FrontDeskService.Desk desk(@PathVariable UUID organizationId) {
        return desk.desk(organizationId);
    }

    @GetMapping("/api/v1/front-desk/{organizationId}/patients")
    public List<FrontDeskService.DeskPatient> search(@PathVariable UUID organizationId,
                                                     @RequestParam(defaultValue = "") String q) {
        return desk.search(organizationId, q);
    }

    @PostMapping("/api/v1/front-desk/{organizationId}/patients")
    @ResponseStatus(HttpStatus.CREATED)
    public FrontDeskService.DeskPatient register(@PathVariable UUID organizationId,
                                                 @Valid @RequestBody FrontDeskService.RegisterRequest request) {
        return desk.register(organizationId, request);
    }

    @PostMapping("/api/v1/front-desk/{organizationId}/patients/link")
    @ResponseStatus(HttpStatus.CREATED)
    public FrontDeskService.DeskPatient link(@PathVariable UUID organizationId,
                                             @Valid @RequestBody FrontDeskService.LinkRequest request) {
        return desk.link(organizationId, request);
    }

    @GetMapping("/api/v1/front-desk/{organizationId}/patients/{patientId}")
    public FrontDeskService.PatientDetail patient(@PathVariable UUID organizationId, @PathVariable UUID patientId) {
        return desk.patient(organizationId, patientId);
    }

    @PutMapping("/api/v1/front-desk/{organizationId}/patients/{patientId}/hospital-number")
    public FrontDeskService.DeskPatient hospitalNumber(@PathVariable UUID organizationId, @PathVariable UUID patientId,
                                                       @Valid @RequestBody HospitalNumberRequest request) {
        return desk.updateHospitalNumber(organizationId, patientId, request.hospitalNumber());
    }

    @GetMapping("/api/v1/front-desk/{organizationId}/schedule")
    public List<FrontDeskService.DeskAppointment> schedule(@PathVariable UUID organizationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return desk.schedule(organizationId, date);
    }

    @GetMapping("/api/v1/front-desk/{organizationId}/day-summary")
    public FrontDeskService.DaySummary daySummary(@PathVariable UUID organizationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return desk.daySummary(organizationId, date);
    }

    @GetMapping("/api/v1/organizations/{organizationId}/invitations")
    public List<StaffInvitationService.PendingInvitation> pending(@PathVariable UUID organizationId) {
        return invitations.pending(organizationId);
    }

    @PostMapping("/api/v1/organizations/{organizationId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public StaffInvitationService.PendingInvitation invite(@PathVariable UUID organizationId,
                                                          @Valid @RequestBody StaffInvitationService.InviteRequest request) {
        return invitations.invite(organizationId, request);
    }

    @PostMapping("/api/v1/organizations/{organizationId}/doctor-invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public StaffInvitationService.PendingInvitation inviteDoctor(@PathVariable UUID organizationId,
                                                                @Valid @RequestBody StaffInvitationService.DoctorInviteRequest request) {
        return invitations.inviteDoctor(organizationId, request);
    }

    @DeleteMapping("/api/v1/organizations/{organizationId}/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID organizationId, @PathVariable UUID invitationId) {
        invitations.revoke(organizationId, invitationId);
    }

    @PostMapping("/api/v1/staff-invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void accept(@Valid @RequestBody AcceptInvitationRequest request) {
        invitations.accept(request);
    }

    @PostMapping("/api/v1/front-desk/{organizationId}/patients/{patientId}/invitation")
    @ResponseStatus(HttpStatus.CREATED)
    public PatientInvitationService.Sent invitePatient(@PathVariable UUID organizationId, @PathVariable UUID patientId,
                                                       @Valid @RequestBody PatientInvitationService.InviteRequest request) {
        return patientInvitations.invite(organizationId, patientId, request);
    }

    @PostMapping("/api/v1/patient-invitations/preview")
    public PatientInvitationService.Preview previewPatientInvitation(@Valid @RequestBody PatientInvitationService.PreviewRequest request) {
        return patientInvitations.preview(request);
    }

    @PostMapping("/api/v1/patient-invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void acceptPatientInvitation(@Valid @RequestBody PatientInvitationService.AcceptRequest request) {
        patientInvitations.accept(request);
    }
}
