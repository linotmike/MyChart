package com.MyChart.dto;

import com.MyChart.models.LabComponent;
import com.MyChart.models.LabResult;
import com.MyChart.models.LabResultStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class LabResultDtos {
    private LabResultDtos() {}

    public record ComponentInput(@NotBlank @Size(max = 80) String name, @NotBlank @Size(max = 40) String value,
                                 @Size(max = 20) String unit, BigDecimal low, BigDecimal high, boolean abnormal) {
    }

    /** {@code release} shows the result to the patient right away; otherwise a provider releases it later. */
    public record RecordResultRequest(@NotBlank @Size(max = 120) String name,
                                      @NotNull @PastOrPresent Instant collectedAt,
                                      @NotNull LabResultStatus status,
                                      UUID performingFacilityId,
                                      @NotEmpty @Size(max = 50) List<@Valid @NotNull ComponentInput> components,
                                      @Size(max = 1000) String note,
                                      boolean release) {
    }

    public record ReleaseRequest(@Size(max = 1000) String note) {
    }

    public record ResultStatusRequest(@NotNull LabResultStatus status) {
    }

    public record ComponentResponse(String name, String value, String unit, String range, String flag) {
        static ComponentResponse from(LabComponent component) {
            return new ComponentResponse(component.getName(), component.getValue(),
                    component.getUnit() == null ? "" : component.getUnit(), component.range(), component.getFlag());
        }
    }

    public record LabResultResponse(UUID id, String name, Instant collectedAt, String orderedBy, String performedAt,
                                    LabResultStatus status, boolean released, Instant releasedAt, boolean isNew,
                                    String note, List<ComponentResponse> components, String source) {
        public static LabResultResponse from(LabResult result) {
            return new LabResultResponse(result.getId(), result.getName(), result.getCollectedAt(),
                    result.getOrderedBy().getDisplayName(),
                    result.getPerformingFacility() == null ? null : result.getPerformingFacility().getName(),
                    result.getStatus(), result.isReleased(), result.getReleasedAt(),
                    result.isReleased() && result.getPatientViewedAt() == null, result.getNote(),
                    result.getComponents().stream().map(ComponentResponse::from).toList(),
                    ClinicalRecordDtos.sourceName(result.getSourceFacility()));
        }
    }
}
