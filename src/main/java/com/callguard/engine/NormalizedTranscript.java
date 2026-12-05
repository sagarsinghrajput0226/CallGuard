package com.callguard.engine;

import com.callguard.entity.SpeakerRole;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validated, ordered, and speaker-partitioned transcript view consumed by policy evaluators.
 */
public final class NormalizedTranscript {

    private final String callId;
    private final List<TranscriptTurnInput> allTurns;
    private final List<TranscriptTurnInput> agentTurns;
    private final List<TranscriptTurnInput> customerTurns;

    private NormalizedTranscript(
            String callId,
            List<TranscriptTurnInput> allTurns,
            List<TranscriptTurnInput> agentTurns,
            List<TranscriptTurnInput> customerTurns
    ) {
        this.callId = callId;
        this.allTurns = List.copyOf(allTurns);
        this.agentTurns = List.copyOf(agentTurns);
        this.customerTurns = List.copyOf(customerTurns);
    }

    public static NormalizedTranscript from(String callId, List<TranscriptTurnInput> rawTurns) {
        if (callId == null || callId.isBlank()) {
            throw new InvalidTranscriptException("callId must not be blank");
        }
        if (rawTurns == null || rawTurns.isEmpty()) {
            throw new InvalidTranscriptException("Transcript must contain at least one turn");
        }

        List<TranscriptTurnInput> sorted = new ArrayList<>(rawTurns.size());
        Set<Integer> seenIndices = new HashSet<>(rawTurns.size());

        for (int i = 0; i < rawTurns.size(); i++) {
            TranscriptTurnInput turn = rawTurns.get(i);
            if (turn == null) {
                throw new InvalidTranscriptException("Transcript turn at position " + i + " must not be null");
            }
            if (turn.turnIndex() < 0) {
                throw new InvalidTranscriptException("turnIndex must be non-negative: " + turn.turnIndex());
            }
            if (!seenIndices.add(turn.turnIndex())) {
                throw new InvalidTranscriptException("Duplicate turnIndex detected: " + turn.turnIndex());
            }
            if (turn.speakerRole() == null) {
                throw new InvalidTranscriptException("speakerRole must not be null at turnIndex " + turn.turnIndex());
            }
            if (turn.text() == null || turn.text().isBlank()) {
                throw new InvalidTranscriptException("Utterance text must not be blank at turnIndex " + turn.turnIndex());
            }
            if (turn.offsetSeconds() != null && turn.offsetSeconds() < 0) {
                throw new InvalidTranscriptException("offsetSeconds must be non-negative at turnIndex " + turn.turnIndex());
            }
            sorted.add(new TranscriptTurnInput(
                    turn.turnIndex(),
                    turn.speakerRole(),
                    turn.text().trim(),
                    turn.offsetSeconds()
            ));
        }

        sorted.sort(Comparator.comparingInt(TranscriptTurnInput::turnIndex));

        List<TranscriptTurnInput> agent = sorted.stream()
                .filter(t -> t.speakerRole() == SpeakerRole.AGENT)
                .toList();
        List<TranscriptTurnInput> customer = sorted.stream()
                .filter(t -> t.speakerRole() == SpeakerRole.CUSTOMER)
                .toList();

        return new NormalizedTranscript(callId.trim(), sorted, agent, customer);
    }

    public String callId() {
        return callId;
    }

    public List<TranscriptTurnInput> allTurns() {
        return allTurns;
    }

    public List<TranscriptTurnInput> agentTurns() {
        return agentTurns;
    }

    public List<TranscriptTurnInput> customerTurns() {
        return customerTurns;
    }
}
