package com.callguard.dto;

import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable explainable policy violation DTO.
 */
public record PolicyViolationDto(
        UUID id,
        String policyId,
        String policyVersion,
        ViolationCategory category,
        Severity severity,
        SpeakerRole speakerRole,
        Integer turnIndex,
        String matchedExcerpt,
        String explanation,
        boolean requiresEscalation,
        Instant createdAt
) {
}
