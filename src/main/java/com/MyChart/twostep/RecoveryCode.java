package com.MyChart.twostep;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A one-time code for signing in without the phone. Only a hash is kept. */
@Entity
@Table(name = "two_step_recovery_codes")
public class RecoveryCode {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;
    @Column(name = "code_hash", nullable = false, length = 100, updatable = false)
    private String codeHash;
    @Column(name = "used_at")
    private Instant usedAt;

    protected RecoveryCode() {}

    public RecoveryCode(UUID accountId, String codeHash) {
        this.accountId = accountId;
        this.codeHash = codeHash;
    }

    public String getCodeHash() { return codeHash; }
    public Instant getUsedAt() { return usedAt; }
    public void setUsedAt(Instant usedAt) { this.usedAt = usedAt; }
}
