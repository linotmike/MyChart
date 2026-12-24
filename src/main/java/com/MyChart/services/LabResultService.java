package com.MyChart.services;

import com.MyChart.connect.ConnectedRecords;
import com.MyChart.audit.Audited;
import com.MyChart.dto.LabResultDtos.ComponentInput;
import com.MyChart.dto.LabResultDtos.LabResultResponse;
import com.MyChart.dto.LabResultDtos.RecordResultRequest;
import com.MyChart.dto.LabResultDtos.ReleaseRequest;
import com.MyChart.dto.LabResultDtos.ResultStatusRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.AccountRole;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.LabComponent;
import com.MyChart.models.LabResult;
import com.MyChart.models.LabResultStatus;
import com.MyChart.models.Patient;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.LabResultRepository;
import com.MyChart.repositories.PatientRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lab results on a patient's record.
 *
 * <p>Providers with access enter results and decide when the patient sees them, so a worrying value can be
 * explained first. Patients see only released results. Results are never deleted: a mistake is marked
 * entered in error, which hides it from everyone but keeps it in the database and the access log.
 */
@Service
@Transactional
public class LabResultService {
    private final LabResultRepository results;
    private final PatientRepository patients;
    private final FacilityRepository facilities;
    private final ClinicalAccess access;
    private final Notifier notifier;

    public LabResultService(LabResultRepository results, PatientRepository patients, FacilityRepository facilities,
                            ClinicalAccess access, Notifier notifier) {
        this.results = results;
        this.patients = patients;
        this.facilities = facilities;
        this.access = access;
        this.notifier = notifier;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.RESULT_LIST, patient = "#patientId")
    public List<LabResultResponse> list(UUID patientId) {
        boolean patientView = isPatient();
        return results.findByPatient_IdAndStatusNotOrderByCollectedAtDesc(patientId, LabResultStatus.ENTERED_IN_ERROR)
                .stream().filter(result -> !patientView || result.isReleased()).map(LabResultResponse::from).toList();
    }

    /** Opening a released result as the patient marks it seen. */
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.RESULT_VIEW, patient = "#patientId", resource = "#resultId")
    public LabResultResponse view(UUID patientId, UUID resultId) {
        LabResult result = find(patientId, resultId);
        if (isPatient()) {
            if (!result.isReleased() || result.getStatus() == LabResultStatus.ENTERED_IN_ERROR) {
                throw new ResourceNotFoundException("Result not found");
            }
            result.markViewed(Instant.now());
        }
        return LabResultResponse.from(result);
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.RESULT_RECORD, patient = "#patientId", resource = "#result?.id()")
    public LabResultResponse record(UUID patientId, RecordResultRequest request) {
        if (request.status() == LabResultStatus.ENTERED_IN_ERROR) throw new BadRequestException("Choose preliminary or final");
        LabResult result = new LabResult();
        result.setPatient(patient(patientId));
        result.setName(request.name().trim());
        result.setCollectedAt(request.collectedAt());
        result.setStatus(request.status());
        result.setOrderedBy(access.currentProvider());
        result.setNote(optional(request.note()));
        if (request.performingFacilityId() != null) {
            result.setPerformingFacility(facilities.findById(request.performingFacilityId())
                    .filter(facility -> facility.getStatus() == FacilityStatus.ACTIVE)
                    .orElseThrow(() -> new BadRequestException("Choose an active facility")));
            // A facility whose own system holds its results sends them itself; entering them here too would duplicate them.
            if (result.getPerformingFacility().getCapabilities().resultsAuthority() == com.MyChart.models.WorkflowAuthority.EXTERNAL) {
                throw new BadRequestException(result.getPerformingFacility().getName()
                        + " sends its results from its own system, so they appear here automatically");
            }
        }
        for (ComponentInput input : request.components()) {
            if (input.low() != null && input.high() != null && input.low().compareTo(input.high()) > 0) {
                throw new BadRequestException("The range for " + input.name().trim() + " is reversed");
            }
            result.getComponents().add(new LabComponent(input.name().trim(), input.value().trim(), optional(input.unit()),
                    input.low(), input.high(), input.abnormal()));
        }
        results.save(result);
        if (request.release()) release(result);
        return LabResultResponse.from(result);
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.RESULT_RELEASE, patient = "#patientId", resource = "#resultId")
    public LabResultResponse release(UUID patientId, UUID resultId, ReleaseRequest request) {
        LabResult result = find(patientId, resultId);
        if (result.getStatus() == LabResultStatus.ENTERED_IN_ERROR) throw new BadRequestException("This result was entered in error");
        if (result.isReleased()) throw new ConflictException("This result is already visible to the patient");
        String note = optional(request.note());
        if (note != null) result.setNote(note);
        release(result);
        return LabResultResponse.from(result);
    }

    /**
     * Preliminary results can be made final. Any result can be marked entered in error, which hides it
     * everywhere. Nothing else changes a recorded result: enter a new one instead.
     */
    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.RESULT_UPDATE, patient = "#patientId", resource = "#resultId")
    public LabResultResponse setStatus(UUID patientId, UUID resultId, ResultStatusRequest request) {
        LabResult result = find(patientId, resultId);
        ConnectedRecords.requireLocal(result.getSourceFacility());
        LabResultStatus from = result.getStatus(), to = request.status();
        boolean allowed = from == LabResultStatus.PRELIMINARY && to == LabResultStatus.FINAL
                || from != LabResultStatus.ENTERED_IN_ERROR && to == LabResultStatus.ENTERED_IN_ERROR;
        if (!allowed) throw new BadRequestException("A result can go from preliminary to final, or be marked entered in error");
        result.setStatus(to);
        return LabResultResponse.from(result);
    }

    private void release(LabResult result) {
        result.release(access.currentProvider(), Instant.now());
        notifier.patient(result.getPatient(), "A new test result is ready", "Your doctor released a new test result.", "results");
    }

    private LabResult find(UUID patientId, UUID resultId) {
        return results.findByIdAndPatient_Id(resultId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Result not found"));
    }

    private Patient patient(UUID id) {
        return patients.findById(id).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    private boolean isPatient() {
        return access.currentAccount().getRole() == AccountRole.PATIENT;
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
