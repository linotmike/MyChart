package com.MyChart.connect;

import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Facility;
import com.MyChart.models.RecordSystem;
import com.MyChart.repositories.FacilityRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Platform administrators connect a facility's own EMR: where its record lives, and the keys its EMR uses. */
@RestController
@RequestMapping("/api/v1/admin/facilities/{facilityId}")
@Profile({"local", "staging", "prod"})
public class ConnectionAdminController {
    public record ConnectionRequest(@NotNull RecordSystem recordSystem, @Size(max = 80) String externalSystemName,
                                    boolean autoReleaseResults) {}

    public record ConnectionResponse(UUID facilityId, RecordSystem recordSystem, String externalSystemName,
                                     boolean autoReleaseResults) {
        static ConnectionResponse from(Facility facility) {
            return new ConnectionResponse(facility.getId(), facility.getRecordSystem(), facility.getExternalSystemName(),
                    facility.isAutoReleaseResults());
        }
    }

    public record KeyRequest(@NotBlank @Size(max = 80) String name) {}

    private final FacilityRepository facilities;
    private final IntegrationKeyService keys;

    public ConnectionAdminController(FacilityRepository facilities, IntegrationKeyService keys) {
        this.facilities = facilities;
        this.keys = keys;
    }

    @GetMapping("/connection")
    @Transactional(readOnly = true)
    public ConnectionResponse connection(@PathVariable UUID facilityId) {
        return ConnectionResponse.from(facility(facilityId));
    }

    @PutMapping("/connection")
    @Transactional
    public ConnectionResponse connect(@PathVariable UUID facilityId, @Valid @RequestBody ConnectionRequest request) {
        Facility facility = facility(facilityId);
        facility.setRecordSystem(request.recordSystem());
        String name = request.externalSystemName() == null || request.externalSystemName().isBlank() ? null
                : request.externalSystemName().trim();
        facility.setExternalSystemName(request.recordSystem() == RecordSystem.EXTERNAL ? name : null);
        facility.setAutoReleaseResults(request.recordSystem() == RecordSystem.EXTERNAL && request.autoReleaseResults());
        return ConnectionResponse.from(facility);
    }

    @GetMapping("/integration-keys")
    public List<IntegrationKeyService.KeySummary> keys(@PathVariable UUID facilityId) {
        facility(facilityId);
        return keys.list(facilityId);
    }

    @PostMapping("/integration-keys")
    @ResponseStatus(HttpStatus.CREATED)
    public IntegrationKeyService.IssuedKey issue(@PathVariable UUID facilityId, @Valid @RequestBody KeyRequest request) {
        return keys.issue(facilityId, request.name());
    }

    @DeleteMapping("/integration-keys/{keyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID facilityId, @PathVariable UUID keyId) {
        keys.revoke(facilityId, keyId);
    }

    private Facility facility(UUID id) {
        return facilities.findById(id).orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
    }
}
