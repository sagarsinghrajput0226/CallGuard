package com.callguard.policy;

import java.util.List;
import java.util.Map;

/**
 * Immutable matching and rule parameters for a configurable deterministic policy.
 */
public record PolicyRuleParameters(
        List<String> matchPatterns,
        List<String> exclusionPatterns,
        Map<String, List<String>> requiredGroups,
        List<String> customerTriggerPatterns,
        List<String> agentResolutionPatterns
) {

    public PolicyRuleParameters {
        matchPatterns = matchPatterns == null ? List.of() : List.copyOf(matchPatterns);
        exclusionPatterns = exclusionPatterns == null ? List.of() : List.copyOf(exclusionPatterns);
        requiredGroups = requiredGroups == null ? Map.of() : copyMapOfLists(requiredGroups);
        customerTriggerPatterns = customerTriggerPatterns == null ? List.of() : List.copyOf(customerTriggerPatterns);
        agentResolutionPatterns = agentResolutionPatterns == null ? List.of() : List.copyOf(agentResolutionPatterns);
    }

    public static PolicyRuleParameters empty() {
        return new PolicyRuleParameters(List.of(), List.of(), Map.of(), List.of(), List.of());
    }

    private static Map<String, List<String>> copyMapOfLists(Map<String, List<String>> source) {
        return source.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        e -> e.getValue() == null ? List.of() : List.copyOf(e.getValue())
                ));
    }
}
