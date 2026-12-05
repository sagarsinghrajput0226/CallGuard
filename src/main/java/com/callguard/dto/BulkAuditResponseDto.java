package com.callguard.dto;

import com.callguard.entity.BulkBatchStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable response DTO summarizing a bulk audit batch and its per-item outcomes.
 */
public record BulkAuditResponseDto(
        UUID batchId,
        BulkBatchStatus status,
        String policyVersion,
        int totalSubmitted,
        int succeededCount,
        int duplicateCount,
        int failedCount,
        Instant createdAt,
        Instant completedAt,
        List<BulkAuditItemResultDto> items
) {

    public BulkAuditResponseDto {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
