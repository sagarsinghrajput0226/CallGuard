package com.callguard.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/**
 * Immutable HTTP payload for {@code POST /api/v1/audits}, paired with the {@code Idempotency-Key} header.
 */
@Schema(description = "Voice-agent call transcript submission payload")
public record SubmitAuditHttpRequest(
        @Schema(description = "Unique caller-supplied identifier for the voice call", example = "call-2026-1205-001")
        @NotBlank(message = "callId must not be blank")
        @Size(max = 128, message = "callId must not exceed 128 characters")
        String callId,

        @Schema(description = "Optional policy version; defaults to active catalog version when omitted", example = "1.0.0")
        @Size(max = 32, message = "policyVersion must not exceed 32 characters")
        String policyVersion,

        @Schema(description = "Optional voice agent identifier", example = "voice-agent-us-east-04")
        @Size(max = 128, message = "agentId must not exceed 128 characters")
        String agentId,

        @Schema(description = "Optional campaign or queue name", example = "retail-wealth-outbound")
        @Size(max = 128, message = "campaignOrQueue must not exceed 128 characters")
        String campaignOrQueue,

        @Schema(description = "Optional UTC timestamp when the call occurred", example = "2026-12-05T10:15:30Z")
        Instant callTimestamp,

        @Schema(description = "Ordered list of conversation turns")
        @NotEmpty(message = "turns must contain at least one utterance")
        @Valid
        List<TranscriptTurnDto> turns
) {

    public SubmitAuditHttpRequest {
        turns = turns == null ? List.of() : List.copyOf(turns);
    }

    public AuditCallRequest toServiceRequest(String idempotencyKey) {
        return new AuditCallRequest(
                callId,
                idempotencyKey,
                policyVersion,
                agentId,
                campaignOrQueue,
                callTimestamp,
                turns
        );
    }
}
