package com.callguard.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Immutable request DTO to re-evaluate an existing audited call under a target policy version.
 */
public record ReEvaluateAuditRequest(
        @NotBlank(message = "targetPolicyVersion must not be blank")
        @Size(max = 32, message = "targetPolicyVersion must not exceed 32 characters")
        String targetPolicyVersion,

        @Size(max = 160, message = "idempotencyKey must not exceed 160 characters")
        String idempotencyKey
) {
}
