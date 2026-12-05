package com.callguard.engine;

import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Evaluates DIS-001: Transcript-level verification that mandatory disclosures appear in agent turns.
 */
@Component
public class MissingDisclosureEvaluator implements PolicyEvaluator {

    private final PatternMatchHelper matchHelper;

    public MissingDisclosureEvaluator(PatternMatchHelper matchHelper) {
        this.matchHelper = matchHelper;
    }

    @Override
    public ViolationCategory supportedCategory() {
        return ViolationCategory.MISSING_DISCLOSURE;
    }

    @Override
    public List<PolicyViolation> evaluate(PolicyDefinition policy, NormalizedTranscript transcript) {
        List<TranscriptTurnInput> agentTurns = transcript.agentTurns();
        Map<String, List<String>> requiredGroups = policy.parameters().requiredGroups();
        if (agentTurns.isEmpty() || requiredGroups.isEmpty()) {
            return List.of();
        }

        List<String> missingGroups = new ArrayList<>();
        for (Map.Entry<String, List<String>> group : requiredGroups.entrySet()) {
            boolean satisfied = agentTurns.stream()
                    .anyMatch(turn -> matchHelper.matchesAny(turn.text(), group.getValue()));
            if (!satisfied) {
                missingGroups.add(group.getKey());
            }
        }

        if (missingGroups.isEmpty()) {
            return List.of();
        }

        String missingList = String.join(", ", missingGroups);
        return List.of(new PolicyViolation(
                policy.policyId(),
                policy.policyVersion(),
                policy.category(),
                policy.severity(),
                SpeakerRole.AGENT,
                null,
                "Missing mandatory disclosure group(s): " + missingList,
                String.format(
                        "Agent failed to deliver required disclosure(s) [%s] across %d agent turn(s) under policy %s (v%s).",
                        missingList,
                        agentTurns.size(),
                        policy.policyId(),
                        policy.policyVersion()
                ),
                policy.requiresEscalation()
        ));
    }
}
