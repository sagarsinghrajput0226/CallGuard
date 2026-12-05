package com.callguard.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Tracks a bulk audit submission batch and its per-item outcome counts.
 */
@Entity
@Table(
        name = "bulk_audit_batches",
        indexes = {
                @Index(name = "idx_bulk_batches_created_at", columnList = "created_at"),
                @Index(name = "idx_bulk_batches_status", columnList = "status")
        }
)
public class BulkAuditBatchRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private Long version;

    @Column(name = "policy_version", nullable = false, length = 32)
    private String policyVersion;

    @Column(name = "total_submitted", nullable = false)
    private int totalSubmitted;

    @Column(name = "succeeded_count", nullable = false)
    private int succeededCount;

    @Column(name = "duplicate_count", nullable = false)
    private int duplicateCount;

    @Column(name = "failed_count", nullable = false)
    private int failedCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private BulkBatchStatus status = BulkBatchStatus.PROCESSING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected BulkAuditBatchRecord() {
    }

    public BulkAuditBatchRecord(String policyVersion, int totalSubmitted) {
        if (totalSubmitted < 0) {
            throw new IllegalArgumentException("totalSubmitted must be non-negative");
        }
        this.policyVersion = Objects.requireNonNull(policyVersion, "policyVersion must not be null");
        this.totalSubmitted = totalSubmitted;
        this.status = BulkBatchStatus.PROCESSING;
    }

    public void markCompleted(int succeededCount, int duplicateCount, int failedCount) {
        this.succeededCount = succeededCount;
        this.duplicateCount = duplicateCount;
        this.failedCount = failedCount;
        this.completedAt = Instant.now();

        if (failedCount == 0) {
            this.status = BulkBatchStatus.COMPLETED;
        } else if (succeededCount > 0 || duplicateCount > 0) {
            this.status = BulkBatchStatus.PARTIAL_FAILURE;
        } else {
            this.status = BulkBatchStatus.FAILED;
        }
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Long getVersion() {
        return version;
    }

    public String getPolicyVersion() {
        return policyVersion;
    }

    public int getTotalSubmitted() {
        return totalSubmitted;
    }

    public int getSucceededCount() {
        return succeededCount;
    }

    public int getDuplicateCount() {
        return duplicateCount;
    }

    public int getFailedCount() {
        return failedCount;
    }

    public BulkBatchStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
