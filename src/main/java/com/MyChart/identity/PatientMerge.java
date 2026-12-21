package com.MyChart.identity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A link between two records, with exactly which rows moved, so it can be undone. */
@Entity
@Table(name = "patient_merges")
public class PatientMerge {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "match_id", nullable = false, updatable = false)
    private UUID matchId;
    @Column(name = "source_id", nullable = false, updatable = false)
    private UUID sourceId;
    @Column(name = "target_id", nullable = false, updatable = false)
    private UUID targetId;
    /** JSON: table name to the ids moved from source to target. */
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String moved;
    @Column(name = "merged_at", nullable = false, updatable = false)
    private Instant mergedAt;
    @Column(name = "merged_by_account_id", nullable = false, updatable = false)
    private UUID mergedByAccountId;
    @Column(name = "unmerged_at")
    private Instant unmergedAt;
    @Column(name = "unmerged_by_account_id")
    private UUID unmergedByAccountId;

    protected PatientMerge() {}

    public PatientMerge(UUID matchId, UUID sourceId, UUID targetId, String moved, UUID mergedByAccountId) {
        this.matchId = matchId;
        this.sourceId = sourceId;
        this.targetId = targetId;
        this.moved = moved;
        this.mergedByAccountId = mergedByAccountId;
        this.mergedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getMatchId() { return matchId; }
    public UUID getSourceId() { return sourceId; }
    public UUID getTargetId() { return targetId; }
    public String getMoved() { return moved; }
    public Instant getMergedAt() { return mergedAt; }
    public Instant getUnmergedAt() { return unmergedAt; }

    public void undo(UUID accountId) {
        this.unmergedAt = Instant.now();
        this.unmergedByAccountId = accountId;
    }
}
