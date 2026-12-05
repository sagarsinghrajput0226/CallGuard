package com.callguard.engine;

import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Evaluates FIN-001: Unauthorized financial guarantees in agent utterances.
 */
@Component
public class FinancialGuaranteeEvaluator extends AbstractAgentTurnPatternEvaluator {

    public FinancialGuaranteeEvaluator(PatternMatchHelper matchHelper) {
        super(matchHelper);
    }

    @Autowired
    public FinancialGuaranteeEvaluator(PatternMatchHelper matchHelper, PiiRedactor piiRedactor) {
        super(matchHelper, piiRedactor);
    }

    @Override
    public ViolationCategory supportedCategory() {
        return ViolationCategory.FINANCIAL_GUARANTEE;
    }

    @Override
    protected String buildExplanation(
            PolicyDefinition policy,
            TranscriptTurnInput turn,
            PatternMatchHelper.TextMatch match
    ) {
        return String.format(
                "Agent utterance at turn %d matched prohibited financial guarantee phrase '%s' under policy %s (v%s).",
                turn.turnIndex(),
                match.matchedText(),
                policy.policyId(),
                policy.policyVersion()
        );
    }
}
