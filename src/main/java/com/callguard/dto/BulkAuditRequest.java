package com.callguard.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Immutable bulk audit request DTO.
 * Individual call items are validated and processed independently so one invalid item
 * does not discard valid calls in the same batch.
 */
public record BulkAuditRequest(
        @Size(max = 32, message = "defaultPolicyVersion must not exceed 32 characters")
        String defaultPolicyVersion,

        @NotEmpty(message = "calls must contain at least one audit request")
        List<AuditCallRequest> calls
) {

    public BulkAuditRequest {
        calls = calls == null ? List.of() : List.copyOf(calls);
    }
}
