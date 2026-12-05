package com.callguard.engine;

import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;

import java.util.Objects;

/**
 * Immutable explainable policy violation produced by a deterministic evaluator.
 */
public record PolicyViolation(
        String policyId,
        String policyVersion,
        ViolationCategory category,
        Severity severity,
        SpeakerRole speakerRole,
        Integer turnIndex,
        String matchedEvidence,
        String explanation,
        boolean requiresEscalation
) {

    public PolicyViolation {
        if (policyId == null || policyId.isBlank()) {
            throw new IllegalArgumentException("policyId must not be blank");
        }
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("policyVersion must not be blank");
        }
        Objects.requireNonNull(category, "category must not be null");
        Objects.requireNonNull(severity, "severity must not be null");
        Objects.requireNonNull(speakerRole, "speakerRole must not be null");
        if (explanation == null || explanation.isBlank()) {
            throw new IllegalArgumentException("explanation must not be blank");
        }
    }
}
