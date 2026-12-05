package com.callguard.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Persistent audit record representing a single evaluation (or policy re-evaluation) of a voice-agent call.
 */
@Entity
@Table(
        name = "call_audits",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_call_audits_idempotency_key", columnNames = "idempotency_key")
        },
        indexes = {
                @Index(name = "idx_call_audits_call_id", columnList = "call_id"),
                @Index(name = "idx_call_audits_status", columnList = "status"),
                @Index(name = "idx_call_audits_decision", columnList = "decision"),
                @Index(name = "idx_call_audits_policy_version", columnList = "policy_version"),
                @Index(name = "idx_call_audits_parent_audit_id", columnList = "parent_audit_id"),
                @Index(name = "idx_call_audits_bulk_batch_id", columnList = "bulk_batch_id"),
                @Index(name = "idx_call_audits_created_at", columnList = "created_at")
        }
)
public class CallAuditRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private Long version;

    @Column(name = "call_id", nullable = false, length = 128)
    private String callId;

    @Column(name = "idempotency_key", nullable = false, length = 160)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "policy_version", nullable = false, length = 32)
    private String policyVersion;

    @Column(name = "parent_audit_id")
    private UUID parentAuditId;

    @Column(name = "re_evaluation", nullable = false)
    private boolean reEvaluation;

    @Column(name = "bulk_batch_id")
    private UUID bulkBatchId;

    @Column(name = "agent_id", length = 128)
    private String agentId;

    @Column(name = "campaign_or_queue", length = 128)
    private String campaignOrQueue;

    @Column(name = "call_timestamp")
    private Instant callTimestamp;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private AuditStatus status = AuditStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", length = 24)
    private AuditDecision decision;

    @Column(name = "escalation_required", nullable = false)
    private boolean escalationRequired;

    @Column(name = "escalation_reason", length = 500)
    private String escalationReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "highest_severity", length = 24)
    private Severity highestSeverity;

    @Column(name = "violation_count", nullable = false)
    private int violationCount;

    @Column(name = "summary", length = 2000)
    private String summary;

    @Column(name = "failure_reason", length = 2000)
    private String failureReason;

    @Column(name = "processing_duration_ms", nullable = false)
    private long processingDurationMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "auditRecord", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("turnIndex ASC, createdAt ASC")
    private List<PolicyViolationRecord> violations = new ArrayList<>();

    @OneToMany(mappedBy = "auditRecord", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("turnIndex ASC")
    private List<AuditTranscriptTurn> turns = new ArrayList<>();

    protected CallAuditRecord() {
    }

    public CallAuditRecord(
            String callId,
            String idempotencyKey,
            String requestHash,
            String policyVersion
    ) {
        this.callId = Objects.requireNonNull(callId, "callId must not be null");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        this.requestHash = Objects.requireNonNull(requestHash, "requestHash must not be null");
        this.policyVersion = Objects.requireNonNull(policyVersion, "policyVersion must not be null");
        this.status = AuditStatus.PENDING;
    }

    public void addViolation(PolicyViolationRecord violation) {
        Objects.requireNonNull(violation, "violation must not be null");
        violation.attachTo(this);
        this.violations.add(violation);
        this.violationCount = this.violations.size();
        this.highestSeverity = Severity.max(this.highestSeverity, violation.getSeverity());
        if (violation.isRequiresEscalation()) {
            this.escalationRequired = true;
        }
    }

    public void clearViolations() {
        this.violations.clear();
        this.violationCount = 0;
        this.highestSeverity = null;
        this.escalationRequired = false;
        this.escalationReason = null;
    }

    public void addTurn(AuditTranscriptTurn turn) {
        Objects.requireNonNull(turn, "turn must not be null");
        turn.attachTo(this);
        this.turns.add(turn);
    }

    public void markCompleted(
            AuditDecision decision,
            boolean escalationRequired,
            String escalationReason,
            String summary,
            long processingDurationMs
    ) {
        this.status = AuditStatus.COMPLETED;
        this.decision = Objects.requireNonNull(decision, "decision must not be null for COMPLETED audit");
        this.escalationRequired = escalationRequired;
        this.escalationReason = escalationReason;
        this.summary = summary;
        this.failureReason = null;
        this.processingDurationMs = Math.max(0L, processingDurationMs);
        validateInvariants();
    }

    public void markFailed(String failureReason, long processingDurationMs) {
        if (failureReason == null || failureReason.isBlank()) {
            throw new IllegalArgumentException("failureReason must not be blank for FAILED audit");
        }
        this.status = AuditStatus.FAILED;
        this.decision = null;
        this.failureReason = failureReason;
        this.processingDurationMs = Math.max(0L, processingDurationMs);
        validateInvariants();
    }

    @PrePersist
    void onPrePersist() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
        validateInvariants();
    }

    @PreUpdate
    void onPreUpdate() {
        this.updatedAt = Instant.now();
        validateInvariants();
    }

    /**
     * Enforces mandatory lifecycle and safety invariants at the persistence boundary.
     */
    public void validateInvariants() {
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalStateException("policyVersion must not be blank");
        }
        if (violationCount < 0) {
            throw new IllegalStateException("violationCount must not be negative");
        }
        if (status == AuditStatus.PENDING) {
            if (decision != null) {
                throw new IllegalStateException("PENDING audit must not have a decision");
            }
            if (failureReason != null) {
                throw new IllegalStateException("PENDING audit must not have a failureReason");
            }
        } else if (status == AuditStatus.FAILED) {
            if (decision != null) {
                throw new IllegalStateException("FAILED audit must never have an AuditDecision");
            }
            if (failureReason == null || failureReason.isBlank()) {
                throw new IllegalStateException("FAILED audit must record a non-blank failureReason");
            }
        } else if (status == AuditStatus.COMPLETED) {
            if (decision == null) {
                throw new IllegalStateException("COMPLETED audit must have a non-null AuditDecision");
            }
            if (failureReason != null) {
                throw new IllegalStateException("COMPLETED audit must not have a failureReason");
            }
            if (highestSeverity == Severity.CRITICAL && decision == AuditDecision.PASS) {
                throw new IllegalStateException("CRITICAL violation must never produce a PASS decision");
            }
            if (escalationRequired && decision != AuditDecision.ESCALATED) {
                throw new IllegalStateException("Escalation-required audit must carry ESCALATED decision");
            }
        }
    }

    public UUID getId() {
        return id;
    }

    public Long getVersion() {
        return version;
    }

    public String getCallId() {
        return callId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public String getPolicyVersion() {
        return policyVersion;
    }

    public UUID getParentAuditId() {
        return parentAuditId;
    }

    public void setParentAuditId(UUID parentAuditId) {
        this.parentAuditId = parentAuditId;
    }

    public boolean isReEvaluation() {
        return reEvaluation;
    }

    public void setReEvaluation(boolean reEvaluation) {
        this.reEvaluation = reEvaluation;
    }

    public UUID getBulkBatchId() {
        return bulkBatchId;
    }

    public void setBulkBatchId(UUID bulkBatchId) {
        this.bulkBatchId = bulkBatchId;
    }

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }

    public String getCampaignOrQueue() {
        return campaignOrQueue;
    }

    public void setCampaignOrQueue(String campaignOrQueue) {
        this.campaignOrQueue = campaignOrQueue;
    }

    public Instant getCallTimestamp() {
        return callTimestamp;
    }

    public void setCallTimestamp(Instant callTimestamp) {
        this.callTimestamp = callTimestamp;
    }

    public AuditStatus getStatus() {
        return status;
    }

    public AuditDecision getDecision() {
        return decision;
    }

    public boolean isEscalationRequired() {
        return escalationRequired;
    }

    public String getEscalationReason() {
        return escalationReason;
    }

    public Severity getHighestSeverity() {
        return highestSeverity;
    }

    public int getViolationCount() {
        return violationCount;
    }

    public String getSummary() {
        return summary;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public long getProcessingDurationMs() {
        return processingDurationMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<PolicyViolationRecord> getViolations() {
        return Collections.unmodifiableList(violations);
    }

    public List<AuditTranscriptTurn> getTurns() {
        return Collections.unmodifiableList(turns);
    }
}
