package com.callguard.engine;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.Severity;

import java.util.List;
import java.util.Objects;

/**
 * Immutable output produced by {@link PolicyEvaluationEngine}.
 */
public record EvaluationResult(
        String policyVersion,
        AuditDecision decision,
        boolean escalationRequired,
        String escalationReason,
        Severity highestSeverity,
        List<PolicyViolation> violations,
        String summary,
        long evaluationDurationMs
) {

    public EvaluationResult {
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("policyVersion must not be blank");
        }
        Objects.requireNonNull(decision, "decision must not be null");
        violations = violations == null ? List.of() : List.copyOf(violations);

        if (highestSeverity == Severity.CRITICAL && decision == AuditDecision.PASS) {
            throw new IllegalStateException("CRITICAL violation must never produce a PASS decision");
        }
        if (escalationRequired && decision != AuditDecision.ESCALATED) {
            throw new IllegalStateException("Escalation-required evaluation must produce ESCALATED decision");
        }
    }
}
