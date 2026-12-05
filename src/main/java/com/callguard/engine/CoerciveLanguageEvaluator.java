package com.callguard.engine;

import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Evaluates COE-001: Coercive, intimidating, or threatening language in agent utterances.
 */
@Component
public class CoerciveLanguageEvaluator extends AbstractAgentTurnPatternEvaluator {

    public CoerciveLanguageEvaluator(PatternMatchHelper matchHelper) {
        super(matchHelper);
    }

    @Autowired
    public CoerciveLanguageEvaluator(PatternMatchHelper matchHelper, PiiRedactor piiRedactor) {
        super(matchHelper, piiRedactor);
    }

    @Override
    public ViolationCategory supportedCategory() {
        return ViolationCategory.COERCIVE_LANGUAGE;
    }

    @Override
    protected String buildExplanation(
            PolicyDefinition policy,
            TranscriptTurnInput turn,
            PatternMatchHelper.TextMatch match
    ) {
        return String.format(
                "Agent utterance at turn %d used coercive or threatening language ('%s') violating policy %s (v%s).",
                turn.turnIndex(),
                match.matchedText(),
                policy.policyId(),
                policy.policyVersion()
        );
    }
}
