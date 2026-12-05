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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.util.Objects;
import java.util.UUID;

/**
 * Stored utterance turn belonging to an audited call, enabling deterministic re-evaluation under newer policy versions.
 */
@Entity
@Table(
        name = "audit_transcript_turns",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_audit_turn_index", columnNames = {"audit_id", "turn_index"})
        },
        indexes = {
                @Index(name = "idx_audit_turns_audit_id", columnList = "audit_id")
        }
)
public class AuditTranscriptTurn {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "audit_id", nullable = false)
    private CallAuditRecord auditRecord;

    @Column(name = "turn_index", nullable = false)
    private int turnIndex;

    @Enumerated(EnumType.STRING)
    @Column(name = "speaker_role", nullable = false, length = 24)
    private SpeakerRole speakerRole;

    @Column(name = "utterance_text", nullable = false, length = 4000)
    private String utteranceText;

    @Column(name = "offset_seconds")
    private Integer offsetSeconds;

    protected AuditTranscriptTurn() {
    }

    public AuditTranscriptTurn(
            int turnIndex,
            SpeakerRole speakerRole,
            String utteranceText,
            Integer offsetSeconds
    ) {
        if (turnIndex < 0) {
            throw new IllegalArgumentException("turnIndex must be non-negative");
        }
        this.turnIndex = turnIndex;
        this.speakerRole = Objects.requireNonNull(speakerRole, "speakerRole must not be null");
        this.utteranceText = Objects.requireNonNull(utteranceText, "utteranceText must not be null");
        this.offsetSeconds = offsetSeconds;
    }

    void attachTo(CallAuditRecord auditRecord) {
        this.auditRecord = auditRecord;
    }

    public UUID getId() {
        return id;
    }

    public CallAuditRecord getAuditRecord() {
        return auditRecord;
    }

    public int getTurnIndex() {
        return turnIndex;
    }

    public SpeakerRole getSpeakerRole() {
        return speakerRole;
    }

    public String getUtteranceText() {
        return utteranceText;
    }

    public Integer getOffsetSeconds() {
        return offsetSeconds;
    }
}
