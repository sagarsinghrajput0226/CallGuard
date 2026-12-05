package com.callguard.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Explainable policy violation detected during a call audit.
 */
@Entity
@Table(
        name = "policy_violations",
        indexes = {
                @Index(name = "idx_policy_violations_audit_id", columnList = "audit_id"),
                @Index(name = "idx_policy_violations_category", columnList = "category"),
                @Index(name = "idx_policy_violations_severity", columnList = "severity"),
                @Index(name = "idx_policy_violations_policy_version", columnList = "policy_version")
        }
)
public class PolicyViolationRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "audit_id", nullable = false)
    private CallAuditRecord auditRecord;

    @Column(name = "policy_id", nullable = false, length = 64)
    private String policyId;

    @Column(name = "policy_version", nullable = false, length = 32)
    private String policyVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 40)
    private ViolationCategory category;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 24)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "speaker_role", nullable = false, length = 24)
    private SpeakerRole speakerRole;

    @Column(name = "turn_index")
    private Integer turnIndex;

    @Column(name = "matched_excerpt", length = 1000)
    private String matchedExcerpt;

    @Column(name = "explanation", nullable = false, length = 2000)
    private String explanation;

    @Column(name = "requires_escalation", nullable = false)
    private boolean requiresEscalation;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PolicyViolationRecord() {
    }

    public PolicyViolationRecord(
            String policyId,
            String policyVersion,
            ViolationCategory category,
            Severity severity,
            SpeakerRole speakerRole,
            Integer turnIndex,
            String matchedExcerpt,
            String explanation,
            boolean requiresEscalation
    ) {
        this.policyId = Objects.requireNonNull(policyId, "policyId must not be null");
        this.policyVersion = Objects.requireNonNull(policyVersion, "policyVersion must not be null");
        this.category = Objects.requireNonNull(category, "category must not be null");
        this.severity = Objects.requireNonNull(severity, "severity must not be null");
        this.speakerRole = Objects.requireNonNull(speakerRole, "speakerRole must not be null");
        this.turnIndex = turnIndex;
        this.matchedExcerpt = matchedExcerpt;
        this.explanation = Objects.requireNonNull(explanation, "explanation must not be null");
        this.requiresEscalation = requiresEscalation;
    }

    void attachTo(CallAuditRecord auditRecord) {
        this.auditRecord = auditRecord;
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

    public CallAuditRecord getAuditRecord() {
        return auditRecord;
    }

    public String getPolicyId() {
        return policyId;
    }

    public String getPolicyVersion() {
        return policyVersion;
    }

    public ViolationCategory getCategory() {
        return category;
    }

    public Severity getSeverity() {
        return severity;
    }

    public SpeakerRole getSpeakerRole() {
        return speakerRole;
    }

    public Integer getTurnIndex() {
        return turnIndex;
    }

    public String getMatchedExcerpt() {
        return matchedExcerpt;
    }

    public String getExplanation() {
        return explanation;
    }

    public boolean isRequiresEscalation() {
        return requiresEscalation;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
