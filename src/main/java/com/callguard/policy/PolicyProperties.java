package com.callguard.policy;

import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Binds externalized versioned policy configurations from {@code callguard.policy.*}.
 */
@ConfigurationProperties(prefix = "callguard.policy")
public class PolicyProperties {

    private String activeVersion = "1.0.0";
    private Map<String, List<PolicyConfigEntry>> versions = new LinkedHashMap<>();

    public String getActiveVersion() {
        return activeVersion;
    }

    public void setActiveVersion(String activeVersion) {
        this.activeVersion = activeVersion;
    }

    public Map<String, List<PolicyConfigEntry>> getVersions() {
        return versions;
    }

    public void setVersions(Map<String, List<PolicyConfigEntry>> versions) {
        this.versions = versions;
    }

    public static class PolicyConfigEntry {
        private String policyId;
        private String name;
        private ViolationCategory category;
        private Severity severity;
        private boolean enabled = true;
        private boolean requiresEscalation = false;
        private String description;
        private String deterministicLimitations;
        private List<String> matchPatterns = new ArrayList<>();
        private List<String> exclusionPatterns = new ArrayList<>();
        private Map<String, List<String>> requiredGroups = new LinkedHashMap<>();
        private List<String> customerTriggerPatterns = new ArrayList<>();
        private List<String> agentResolutionPatterns = new ArrayList<>();

        public String getPolicyId() {
            return policyId;
        }

        public void setPolicyId(String policyId) {
            this.policyId = policyId;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public ViolationCategory getCategory() {
            return category;
        }

        public void setCategory(ViolationCategory category) {
            this.category = category;
        }

        public Severity getSeverity() {
            return severity;
        }

        public void setSeverity(Severity severity) {
            this.severity = severity;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isRequiresEscalation() {
            return requiresEscalation;
        }

        public void setRequiresEscalation(boolean requiresEscalation) {
            this.requiresEscalation = requiresEscalation;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getDeterministicLimitations() {
            return deterministicLimitations;
        }

        public void setDeterministicLimitations(String deterministicLimitations) {
            this.deterministicLimitations = deterministicLimitations;
        }

        public List<String> getMatchPatterns() {
            return matchPatterns;
        }

        public void setMatchPatterns(List<String> matchPatterns) {
            this.matchPatterns = matchPatterns;
        }

        public List<String> getExclusionPatterns() {
            return exclusionPatterns;
        }

        public void setExclusionPatterns(List<String> exclusionPatterns) {
            this.exclusionPatterns = exclusionPatterns;
        }

        public Map<String, List<String>> getRequiredGroups() {
            return requiredGroups;
        }

        public void setRequiredGroups(Map<String, List<String>> requiredGroups) {
            this.requiredGroups = requiredGroups;
        }

        public List<String> getCustomerTriggerPatterns() {
            return customerTriggerPatterns;
        }

        public void setCustomerTriggerPatterns(List<String> customerTriggerPatterns) {
            this.customerTriggerPatterns = customerTriggerPatterns;
        }

        public List<String> getAgentResolutionPatterns() {
            return agentResolutionPatterns;
        }

        public void setAgentResolutionPatterns(List<String> agentResolutionPatterns) {
            this.agentResolutionPatterns = agentResolutionPatterns;
        }

        public PolicyDefinition toDefinition(String version) {
            return new PolicyDefinition(
                    policyId,
                    name,
                    version,
                    category,
                    severity,
                    enabled,
                    requiresEscalation,
                    description,
                    deterministicLimitations,
                    new PolicyRuleParameters(
                            matchPatterns,
                            exclusionPatterns,
                            requiredGroups,
                            customerTriggerPatterns,
                            agentResolutionPatterns
                    )
            );
        }
    }
}
