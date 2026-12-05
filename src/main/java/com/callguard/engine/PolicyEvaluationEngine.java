package com.callguard.engine;

import java.util.List;

/**
 * Evaluates voice-agent transcripts against a versioned policy set.
 */
public interface PolicyEvaluationEngine {

    EvaluationResult evaluate(String callId, List<TranscriptTurnInput> turns);

    EvaluationResult evaluate(String callId, List<TranscriptTurnInput> turns, String policyVersion);
}
