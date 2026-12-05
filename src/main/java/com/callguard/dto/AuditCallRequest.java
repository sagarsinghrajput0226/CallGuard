package com.callguard.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/**
 * Immutable request DTO to audit a single voice-agent call transcript.
 */
public record AuditCallRequest(
        @NotBlank(message = "callId must not be blank")
        @Size(max = 128, message = "callId must not exceed 128 characters")
        String callId,

        @NotBlank(message = "idempotencyKey must not be blank")
        @Size(max = 160, message = "idempotencyKey must not exceed 160 characters")
        String idempotencyKey,

        @Size(max = 32, message = "policyVersion must not exceed 32 characters")
        String policyVersion,

        @Size(max = 128, message = "agentId must not exceed 128 characters")
        String agentId,

        @Size(max = 128, message = "campaignOrQueue must not exceed 128 characters")
        String campaignOrQueue,

        Instant callTimestamp,

        @NotEmpty(message = "turns must contain at least one utterance")
        @Valid
        List<TranscriptTurnDto> turns
) {

    public AuditCallRequest {
        turns = turns == null ? List.of() : List.copyOf(turns);
    }
}
