package com.MyChart.organizations;

import com.MyChart.audit.Audited;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderFacilityAffiliation;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.ProviderFacilityAffiliationRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.EmailAddresses;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A hospital's or clinic's administrators choose which approved MyChart doctors work at its facilities. Approving a
 * doctor's licence stays with the platform administrators; working at a facility opens no patient record by itself.
 */
@Service
@Transactional
public class OrganizationDoctorsService {
    private final OrganizationRepository organizations;
    private final FacilityRepository facilities;
    private final ProviderRepository providers;
    private final ProviderFacilityAffiliationRepository affiliations;
    private final OrganizationMemberRepository members;
    private final com.MyChart.services.ClinicalAccess access;

    public OrganizationDoctorsService(OrganizationRepository organizations, FacilityRepository facilities,
                                      ProviderRepository providers, ProviderFacilityAffiliationRepository affiliations,
                                      OrganizationMemberRepository members, com.MyChart.services.ClinicalAccess access) {
        this.members = members;
        this.access = access;
        this.organizations = organizations;
        this.facilities = facilities;
        this.providers = providers;
        this.affiliations = affiliations;
    }

    public record DoctorAt(UUID id, String name, String email, List<Place> facilities) {}
    public record Place(UUID id, String name) {}
    public record AddDoctorRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull UUID facilityId) {}

    @Transactional(readOnly = true)
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public List<DoctorAt> doctors(UUID organizationId) {
        Map<UUID, DoctorAt> byDoctor = new LinkedHashMap<>();
        for (Facility facility : facilities.findByOrganization_IdOrderByNameAsc(organizationId)) {
            for (Provider doctor : affiliations.providersAt(facility.getId())) {
                byDoctor.computeIfAbsent(doctor.getId(), id -> new DoctorAt(id, doctor.getDisplayName(),
                        doctor.getAccount() == null ? null : doctor.getAccount().getEmail(), new ArrayList<>()))
                        .facilities().add(new Place(facility.getId(), facility.getName()));
            }
        }
        return byDoctor.values().stream().sorted(java.util.Comparator.comparing(DoctorAt::name)).toList();
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.ORGANIZATION_DOCTOR_ADD, resource = "#organizationId")
    public DoctorAt add(UUID organizationId, AddDoctorRequest request) {
        Facility facility = facilityOf(organizationId, request.facilityId());
        if (facility.getStatus() != FacilityStatus.ACTIVE) throw new BadRequestException("Suspended facilities cannot take new doctors");
        if (facility.getType() == com.MyChart.models.FacilityType.PHARMACY) throw new BadRequestException("Doctors don't work at a pharmacy in MyChart");
        Provider doctor = providers.findByAccount_Email(EmailAddresses.normalize(request.email()))
                .filter(p -> p.getAccount() != null && p.getAccount().isEnabled() && p.getAccount().getRole() == AccountRole.PROVIDER)
                .orElseThrow(() -> new ResourceNotFoundException("No approved MyChart doctor uses this email. Ask the doctor to apply "
                        + "with \"Are you a doctor or clinic? Apply to join\" on the MyChart sign-in page; once their licence is approved, add them here."));
        var key = new ProviderFacilityAffiliation.Key(doctor.getId(), facility.getId());
        if (affiliations.existsById(key)) throw new ConflictException(doctor.getDisplayName() + " already works at " + facility.getName());
        affiliations.save(new ProviderFacilityAffiliation(doctor.getId(), facility.getId()));
        // A doctor who works here is on the staff list too, as a doctor.
        OrganizationMember member = members.findByOrganization_IdAndAccount_Id(organizationId, doctor.getAccount().getId()).orElse(null);
        UUID by = access.currentAccount().getId();
        if (member == null) members.save(new OrganizationMember(facility.getOrganization(), doctor.getAccount(), OrganizationRole.CLINICIAN, by));
        else if (!member.isActive()) member.add(OrganizationRole.CLINICIAN, by);
        return doctors(organizationId).stream().filter(d -> d.id().equals(doctor.getId())).findFirst().orElseThrow();
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.ORGANIZATION_DOCTOR_REMOVE, resource = "#providerId")
    public void remove(UUID organizationId, UUID facilityId, UUID providerId) {
        facilityOf(organizationId, facilityId);
        var key = new ProviderFacilityAffiliation.Key(providerId, facilityId);
        if (!affiliations.existsById(key)) throw new ResourceNotFoundException("This doctor doesn't work there");
        affiliations.deleteById(key);
    }

    private Facility facilityOf(UUID organizationId, UUID facilityId) {
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        if (organization.getStatus() != FacilityStatus.ACTIVE) throw new ConflictException("This organization is suspended");
        return facilities.findById(facilityId)
                .filter(f -> f.getOrganization() != null && f.getOrganization().getId().equals(organizationId))
                .orElseThrow(() -> new ResourceNotFoundException("Facility not found in this organization"));
    }
}
