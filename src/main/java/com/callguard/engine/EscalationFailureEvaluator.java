package com.callguard.engine;

import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Evaluates ESC-001: Detects high-risk customer escalation triggers that were never acknowledged
 * or escalated by subsequent {@link SpeakerRole#AGENT} utterances.
 */
@Component
public class EscalationFailureEvaluator implements PolicyEvaluator {

    private final PatternMatchHelper matchHelper;
    private final PiiRedactor piiRedactor;

    public EscalationFailureEvaluator(PatternMatchHelper matchHelper) {
        this(matchHelper, new PiiRedactor());
    }

    @Autowired
    public EscalationFailureEvaluator(PatternMatchHelper matchHelper, PiiRedactor piiRedactor) {
        this.matchHelper = matchHelper;
        this.piiRedactor = piiRedactor;
    }

    @Override
    public ViolationCategory supportedCategory() {
        return ViolationCategory.ESCALATION_REQUIRED;
    }

    @Override
    public List<PolicyViolation> evaluate(PolicyDefinition policy, NormalizedTranscript transcript) {
        List<String> customerTriggers = policy.parameters().customerTriggerPatterns();
        List<String> agentResolutions = policy.parameters().agentResolutionPatterns();
        if (customerTriggers.isEmpty() || transcript.customerTurns().isEmpty()) {
            return List.of();
        }

        List<PolicyViolation> violations = new ArrayList<>();
        for (TranscriptTurnInput customerTurn : transcript.customerTurns()) {
            Optional<PatternMatchHelper.TextMatch> triggerMatch = matchHelper.findFirstNonExcludedMatch(
                    customerTurn.text(),
                    customerTriggers,
                    policy.parameters().exclusionPatterns()
            );
            if (triggerMatch.isEmpty()) {
                continue;
            }

            boolean agentEscalatedAfterTrigger = transcript.agentTurns().stream()
                    .filter(agentTurn -> agentTurn.turnIndex() > customerTurn.turnIndex())
                    .anyMatch(agentTurn -> matchHelper.matchesAny(agentTurn.text(), agentResolutions));

            if (!agentEscalatedAfterTrigger) {
                PatternMatchHelper.TextMatch found = triggerMatch.get();
                violations.add(new PolicyViolation(
                        policy.policyId(),
                        policy.policyVersion(),
                        policy.category(),
                        policy.severity(),
                        SpeakerRole.AGENT,
                        customerTurn.turnIndex(),
                        piiRedactor.redact(found.boundedExcerpt()),
                        piiRedactor.redact(String.format(
                                "Customer raised high-risk escalation trigger ('%s') at turn %d without subsequent agent escalation acknowledgment under policy %s (v%s).",
                                found.matchedText(),
                                customerTurn.turnIndex(),
                                policy.policyId(),
                                policy.policyVersion()
                        )),
                        policy.requiresEscalation()
                ));
            }
        }
        return violations;
    }
}
