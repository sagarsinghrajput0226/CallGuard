package com.callguard.dto;

import com.callguard.entity.SpeakerRole;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Immutable DTO representing one utterance turn in a voice-agent transcript.
 */
public record TranscriptTurnDto(
        @NotNull(message = "turnIndex is required")
        @Min(value = 0, message = "turnIndex must be non-negative")
        Integer turnIndex,

        @NotNull(message = "speakerRole is required")
        SpeakerRole speakerRole,

        @NotBlank(message = "text must not be blank")
        @Size(max = 4000, message = "text must not exceed 4000 characters")
        String text,

        @Min(value = 0, message = "offsetSeconds must be non-negative")
        Integer offsetSeconds
) {
}
