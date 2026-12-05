package com.callguard.policy;

import java.util.List;
import java.util.Set;

/**
 * Resolves versioned policy definitions for evaluation.
 */
public interface PolicyCatalog {

    String activeVersion();

    Set<String> availableVersions();

    List<PolicyDefinition> getPolicies(String policyVersion);

    default List<PolicyDefinition> getActivePolicies() {
        return getPolicies(activeVersion());
    }
}
