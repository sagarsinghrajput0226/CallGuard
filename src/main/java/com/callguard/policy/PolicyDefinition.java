package com.callguard.policy;

import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;

import java.util.Objects;

/**
 * Declarative, versioned safety or compliance policy evaluated by CallGuard.
 */
public record PolicyDefinition(
        String policyId,
        String name,
        String policyVersion,
        ViolationCategory category,
        Severity severity,
        boolean enabled,
        boolean requiresEscalation,
        String description,
        String deterministicLimitations,
        PolicyRuleParameters parameters
) {

    public PolicyDefinition {
        if (policyId == null || policyId.isBlank()) {
            throw new IllegalArgumentException("policyId must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("policyVersion must not be blank");
        }
        Objects.requireNonNull(category, "category must not be null");
        Objects.requireNonNull(severity, "severity must not be null");
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("description must not be blank");
        }
        deterministicLimitations = deterministicLimitations == null ? "" : deterministicLimitations;
        parameters = parameters == null ? PolicyRuleParameters.empty() : parameters;
    }

    public PolicyDefinition withEnabled(boolean newEnabled) {
        return new PolicyDefinition(
                policyId,
                name,
                policyVersion,
                category,
                severity,
                newEnabled,
                requiresEscalation,
                description,
                deterministicLimitations,
                parameters
        );
    }
}
