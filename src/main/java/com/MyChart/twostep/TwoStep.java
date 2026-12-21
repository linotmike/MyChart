package com.MyChart.twostep;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** An account's authenticator-app second factor. Present only once the account has turned it on. */
@Entity
@Table(name = "account_two_step")
public class TwoStep {
    @Id
    @Column(name = "account_id")
    private UUID accountId;
    @Column(name = "secret_ciphertext", nullable = false, length = 200)
    private String secretCiphertext;
    @Column(name = "enabled_at", nullable = false)
    private Instant enabledAt;
    @Column(name = "last_used_step", nullable = false)
    private long lastUsedStep;

    protected TwoStep() {}

    public TwoStep(UUID accountId, String secretCiphertext, Instant enabledAt, long lastUsedStep) {
        this.accountId = accountId;
        this.secretCiphertext = secretCiphertext;
        this.enabledAt = enabledAt;
        this.lastUsedStep = lastUsedStep;
    }

    public UUID getAccountId() { return accountId; }
    public String getSecretCiphertext() { return secretCiphertext; }
    public Instant getEnabledAt() { return enabledAt; }
    public long getLastUsedStep() { return lastUsedStep; }
    public void setLastUsedStep(long lastUsedStep) { this.lastUsedStep = lastUsedStep; }
}
