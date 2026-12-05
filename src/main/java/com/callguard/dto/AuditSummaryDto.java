package com.callguard.dto;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.Severity;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable summary DTO for paginated audit queries without loading child collections.
 */
public record AuditSummaryDto(
        UUID id,
        String callId,
        String idempotencyKey,
        String policyVersion,
        UUID parentAuditId,
        boolean reEvaluation,
        UUID bulkBatchId,
        String agentId,
        String campaignOrQueue,
        AuditStatus status,
        AuditDecision decision,
        boolean escalationRequired,
        Severity highestSeverity,
        int violationCount,
        long processingDurationMs,
        Instant createdAt
) {
}
