package com.callguard.engine;

import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyDefinition;

import java.util.List;

/**
 * Strategy interface for deterministic evaluation of a single {@link PolicyDefinition}.
 */
public interface PolicyEvaluator {

    ViolationCategory supportedCategory();

    List<PolicyViolation> evaluate(PolicyDefinition policy, NormalizedTranscript transcript);
}
