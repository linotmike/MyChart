package com.MyChart.testlab;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "test_lab_state")
class TestLabState {
    @Id
    private int id;
    @Column(nullable = false)
    private int generation;
    private Instant createdAt;
    private UUID providerId;
    private UUID patientId;
    private UUID facilityId;
    private UUID organizationId;
    private UUID doctorAccountId;
    private UUID staffAccountId;
    private UUID patientAccountId;
    private UUID frontDeskAccountId;
    @Column(length = 255)
    private String passwordCiphertext;

    protected TestLabState() {}

    int generation() { return generation; }
    Instant createdAt() { return createdAt; }
    UUID providerId() { return providerId; }
    UUID patientId() { return patientId; }
    UUID facilityId() { return facilityId; }
    UUID organizationId() { return organizationId; }
    String passwordCiphertext() { return passwordCiphertext; }
    List<UUID> accountIds() {
        return generation == 0 ? List.of()
                : List.of(doctorAccountId, staffAccountId, patientAccountId, frontDeskAccountId);
    }

    void replace(int generation, UUID providerId, UUID patientId, UUID facilityId, UUID organizationId,
                 List<UUID> accounts, String passwordCiphertext) {
        this.generation = generation;
        this.createdAt = Instant.now();
        this.providerId = providerId;
        this.patientId = patientId;
        this.facilityId = facilityId;
        this.organizationId = organizationId;
        this.doctorAccountId = accounts.get(0);
        this.staffAccountId = accounts.get(1);
        this.patientAccountId = accounts.get(2);
        this.frontDeskAccountId = accounts.get(3);
        this.passwordCiphertext = passwordCiphertext;
    }
}
