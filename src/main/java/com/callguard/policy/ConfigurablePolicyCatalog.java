package com.callguard.policy;

import com.callguard.engine.UnknownPolicyVersionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves versioned policy sets from Spring configuration with deterministic baseline fallback.
 */
@Component
@EnableConfigurationProperties(PolicyProperties.class)
public class ConfigurablePolicyCatalog implements PolicyCatalog {

    private final String activeVersion;
    private final Map<String, List<PolicyDefinition>> versionedPolicies;

    @Autowired
    public ConfigurablePolicyCatalog(PolicyProperties properties) {
        this.activeVersion = (properties.getActiveVersion() == null || properties.getActiveVersion().isBlank())
                ? DefaultPolicySetFactory.DEFAULT_VERSION
                : properties.getActiveVersion().trim();

        Map<String, List<PolicyDefinition>> loaded = new LinkedHashMap<>();
        if (properties.getVersions() != null && !properties.getVersions().isEmpty()) {
            for (Map.Entry<String, List<PolicyProperties.PolicyConfigEntry>> entry : properties.getVersions().entrySet()) {
                String version = entry.getKey();
                List<PolicyDefinition> defs = entry.getValue() == null
                        ? List.of()
                        : entry.getValue().stream().map(item -> item.toDefinition(version)).toList();
                loaded.put(version, List.copyOf(defs));
            }
        }

        if (loaded.isEmpty()) {
            loaded.put(this.activeVersion, DefaultPolicySetFactory.defaultPolicies(this.activeVersion));
        }

        if (!loaded.containsKey(this.activeVersion)) {
            throw new IllegalStateException("Active policy version '" + this.activeVersion + "' is not defined in policy catalog");
        }
        this.versionedPolicies = Collections.unmodifiableMap(loaded);
    }

    public ConfigurablePolicyCatalog(String activeVersion, Map<String, List<PolicyDefinition>> versionedPolicies) {
        this.activeVersion = activeVersion;
        Map<String, List<PolicyDefinition>> copy = new LinkedHashMap<>();
        versionedPolicies.forEach((version, defs) -> copy.put(version, List.copyOf(defs)));
        this.versionedPolicies = Collections.unmodifiableMap(copy);
    }

    @Override
    public String activeVersion() {
        return activeVersion;
    }

    @Override
    public Set<String> availableVersions() {
        return versionedPolicies.keySet();
    }

    @Override
    public List<PolicyDefinition> getPolicies(String policyVersion) {
        String target = (policyVersion == null || policyVersion.isBlank()) ? activeVersion : policyVersion.trim();
        List<PolicyDefinition> policies = versionedPolicies.get(target);
        if (policies == null) {
            throw new UnknownPolicyVersionException("Unknown policy version: " + target);
        }
        return policies;
    }
}
