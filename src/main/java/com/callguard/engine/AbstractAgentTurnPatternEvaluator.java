package com.callguard.engine;

import com.callguard.entity.SpeakerRole;
import com.callguard.policy.PolicyDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shared base evaluator for policies that inspect individual {@link SpeakerRole#AGENT} turns
 * against configurable match and exclusion patterns.
 */
public abstract class AbstractAgentTurnPatternEvaluator implements PolicyEvaluator {

    protected final PatternMatchHelper matchHelper;
    protected final PiiRedactor piiRedactor;

    protected AbstractAgentTurnPatternEvaluator(PatternMatchHelper matchHelper) {
        this(matchHelper, new PiiRedactor());
    }

    protected AbstractAgentTurnPatternEvaluator(PatternMatchHelper matchHelper, PiiRedactor piiRedactor) {
        this.matchHelper = matchHelper;
        this.piiRedactor = piiRedactor;
    }

    @Override
    public List<PolicyViolation> evaluate(PolicyDefinition policy, NormalizedTranscript transcript) {
        List<PolicyViolation> violations = new ArrayList<>();
        for (TranscriptTurnInput turn : transcript.agentTurns()) {
            Optional<PatternMatchHelper.TextMatch> match = matchHelper.findFirstNonExcludedMatch(
                    turn.text(),
                    policy.parameters().matchPatterns(),
                    policy.parameters().exclusionPatterns()
            );
            if (match.isPresent()) {
                PatternMatchHelper.TextMatch found = match.get();
                violations.add(new PolicyViolation(
                        policy.policyId(),
                        policy.policyVersion(),
                        policy.category(),
                        policy.severity(),
                        SpeakerRole.AGENT,
                        turn.turnIndex(),
                        piiRedactor.redact(found.boundedExcerpt()),
                        piiRedactor.redact(buildExplanation(policy, turn, found)),
                        policy.requiresEscalation()
                ));
            }
        }
        return violations;
    }

    protected abstract String buildExplanation(
            PolicyDefinition policy,
            TranscriptTurnInput turn,
            PatternMatchHelper.TextMatch match
    );
}
