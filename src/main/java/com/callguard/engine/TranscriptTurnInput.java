package com.callguard.engine;

import com.callguard.entity.SpeakerRole;

/**
 * Immutable input representation of a single utterance turn in a call transcript.
 */
public record TranscriptTurnInput(
        int turnIndex,
        SpeakerRole speakerRole,
        String text,
        Integer offsetSeconds
) {
}
