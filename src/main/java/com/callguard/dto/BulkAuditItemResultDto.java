package com.callguard.dto;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;

import java.util.UUID;

/**
 * Immutable per-item outcome within a bulk audit batch.
 */
public record BulkAuditItemResultDto(
        int itemIndex,
        String callId,
        String idempotencyKey,
        BulkItemOutcomeStatus outcome,
        UUID auditId,
        AuditStatus auditStatus,
        AuditDecision decision,
        String policyVersion,
        String errorCode,
        String errorMessage
) {
}
