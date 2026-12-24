package com.MyChart.models;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "facilities")
public class Facility {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false, length = 160)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(name = "facility_type", nullable = false, length = 30)
    private FacilityType type;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FacilityOwnership ownership;
    @Column(nullable = false, length = 60)
    private String region;
    @Column(nullable = false, length = 80)
    private String city;
    @Column(name = "sub_city", length = 80)
    private String subCity;
    @Column(name = "address_line", length = 200)
    private String addressLine;
    @Column(length = 30)
    private String phone;
    @Column(name = "license_number", length = 60, unique = true)
    private String licenseNumber;
    /** ID in the Ministry of Health's Master Facility Register, when known. */
    @Column(name = "register_id", length = 60, unique = true)
    private String registerId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FacilityStatus status = FacilityStatus.ACTIVE;
    @Enumerated(EnumType.STRING)
    @Column(name = "record_system", nullable = false, length = 20)
    private RecordSystem recordSystem = RecordSystem.MYCHART;
    @Column(name = "external_system_name", length = 80)
    private String externalSystemName;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id")
    private com.MyChart.organizations.Organization organization;
    @Column(name = "auto_release_results", nullable = false)
    private boolean autoReleaseResults;
    @Enumerated(EnumType.STRING)
    @Column(name = "clinical_authority", length = 20)
    private WorkflowAuthority clinicalAuthority;
    @Enumerated(EnumType.STRING)
    @Column(name = "scheduling_authority", length = 20)
    private WorkflowAuthority schedulingAuthority;
    @Enumerated(EnumType.STRING)
    @Column(name = "refill_authority", length = 20)
    private WorkflowAuthority refillAuthority;
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_authority", length = 20)
    private WorkflowAuthority billingAuthority;
    /** Null follows the clinical authority. */
    @Enumerated(EnumType.STRING)
    @Column(name = "results_authority", length = 20)
    private WorkflowAuthority resultsAuthority;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Facility() {}

    public Facility(String name, FacilityType type, FacilityOwnership ownership, String region, String city) {
        this.name = name;
        this.type = type;
        this.ownership = ownership;
        this.region = region;
        this.city = city;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public FacilityType getType() { return type; }
    public void setType(FacilityType type) { this.type = type; }
    public FacilityOwnership getOwnership() { return ownership; }
    public void setOwnership(FacilityOwnership ownership) { this.ownership = ownership; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
    public String getSubCity() { return subCity; }
    public void setSubCity(String subCity) { this.subCity = subCity; }
    public String getAddressLine() { return addressLine; }
    public void setAddressLine(String addressLine) { this.addressLine = addressLine; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getLicenseNumber() { return licenseNumber; }
    public void setLicenseNumber(String licenseNumber) { this.licenseNumber = licenseNumber; }
    public String getRegisterId() { return registerId; }
    public void setRegisterId(String registerId) { this.registerId = registerId; }
    public FacilityStatus getStatus() { return status; }
    public void setStatus(FacilityStatus status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public RecordSystem getRecordSystem() { return recordSystem; }
    public void setRecordSystem(RecordSystem recordSystem) { this.recordSystem = recordSystem; }
    public String getExternalSystemName() { return externalSystemName; }
    public void setExternalSystemName(String externalSystemName) { this.externalSystemName = externalSystemName; }
    public boolean isAutoReleaseResults() { return autoReleaseResults; }
    public void setAutoReleaseResults(boolean autoReleaseResults) { this.autoReleaseResults = autoReleaseResults; }
    public com.MyChart.organizations.Organization getOrganization() { return organization; }
    public void setOrganization(com.MyChart.organizations.Organization organization) { this.organization = organization; }
    public java.util.UUID getOrganizationId() { return organization == null ? null : organization.getId(); }
    public FacilityCapabilities getCapabilities() {
        WorkflowAuthority legacy = recordSystem == RecordSystem.EXTERNAL ? WorkflowAuthority.EXTERNAL : WorkflowAuthority.NATIVE;
        WorkflowAuthority clinical = clinicalAuthority == null ? legacy : clinicalAuthority;
        return new FacilityCapabilities(clinical,
                schedulingAuthority == null ? legacy : schedulingAuthority,
                refillAuthority == null ? legacy : refillAuthority,
                billingAuthority == null ? WorkflowAuthority.NATIVE : billingAuthority,
                resultsAuthority == null ? clinical : resultsAuthority);
    }
    public void setCapabilities(FacilityCapabilities capabilities) {
        clinicalAuthority = capabilities.clinical();
        schedulingAuthority = capabilities.scheduling();
        refillAuthority = capabilities.refills();
        billingAuthority = capabilities.billing();
        resultsAuthority = capabilities.results();
    }
    public boolean isOperational() {
        return status == FacilityStatus.ACTIVE
                && (organization == null || organization.getStatus() == FacilityStatus.ACTIVE);
    }
    public boolean isConnected() { return getCapabilities().connected(); }
}
