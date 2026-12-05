package com.callguard.dto;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.Severity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable full audit report DTO including violations, turns, lineage, and replay metadata.
 */
public record AuditDetailDto(
        UUID id,
        String callId,
        String idempotencyKey,
        String policyVersion,
        UUID parentAuditId,
        boolean reEvaluation,
        UUID bulkBatchId,
        String agentId,
        String campaignOrQueue,
        Instant callTimestamp,
        AuditStatus status,
        AuditDecision decision,
        boolean escalationRequired,
        String escalationReason,
        Severity highestSeverity,
        int violationCount,
        String summary,
        String failureReason,
        long processingDurationMs,
        Instant createdAt,
        Instant updatedAt,
        boolean idempotentReplay,
        List<PolicyViolationDto> violations,
        List<TranscriptTurnDto> turns
) {

    public AuditDetailDto {
        violations = violations == null ? List.of() : List.copyOf(violations);
        turns = turns == null ? List.of() : List.copyOf(turns);
    }

    public AuditDetailDto asIdempotentReplay(boolean replay) {
        return new AuditDetailDto(
                id,
                callId,
                idempotencyKey,
                policyVersion,
                parentAuditId,
                reEvaluation,
                bulkBatchId,
                agentId,
                campaignOrQueue,
                callTimestamp,
                status,
                decision,
                escalationRequired,
                escalationReason,
                highestSeverity,
                violationCount,
                summary,
                failureReason,
                processingDurationMs,
                createdAt,
                updatedAt,
                replay,
                violations,
                turns
        );
    }
}
