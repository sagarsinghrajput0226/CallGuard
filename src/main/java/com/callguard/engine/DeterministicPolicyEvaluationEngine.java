package com.callguard.engine;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyCatalog;
import com.callguard.policy.PolicyDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Deterministic policy evaluation orchestrator.
 * Validates transcripts, executes all enabled policies, preserves every violation,
 * and enforces strict decision and escalation invariants.
 */
@Service
public class DeterministicPolicyEvaluationEngine implements PolicyEvaluationEngine {

    private final PolicyCatalog policyCatalog;
    private final Map<ViolationCategory, PolicyEvaluator> evaluatorsByCategory;
    private final PiiRedactor piiRedactor;

    public DeterministicPolicyEvaluationEngine(
            PolicyCatalog policyCatalog,
            List<PolicyEvaluator> evaluators
    ) {
        this(policyCatalog, evaluators, new PiiRedactor());
    }

    @Autowired
    public DeterministicPolicyEvaluationEngine(
            PolicyCatalog policyCatalog,
            List<PolicyEvaluator> evaluators,
            PiiRedactor piiRedactor
    ) {
        this.policyCatalog = Objects.requireNonNull(policyCatalog, "policyCatalog must not be null");
        Objects.requireNonNull(evaluators, "evaluators must not be null");
        this.piiRedactor = Objects.requireNonNull(piiRedactor, "piiRedactor must not be null");
        Map<ViolationCategory, PolicyEvaluator> map = new EnumMap<>(ViolationCategory.class);
        for (PolicyEvaluator evaluator : evaluators) {
            PolicyEvaluator previous = map.put(evaluator.supportedCategory(), evaluator);
            if (previous != null) {
                throw new IllegalStateException("Duplicate PolicyEvaluator registered for category " + evaluator.supportedCategory());
            }
        }
        this.evaluatorsByCategory = Map.copyOf(map);
    }

    @Override
    public EvaluationResult evaluate(String callId, List<TranscriptTurnInput> turns) {
        return evaluate(callId, turns, policyCatalog.activeVersion());
    }

    @Override
    public EvaluationResult evaluate(String callId, List<TranscriptTurnInput> turns, String policyVersion) {
        long startNanos = System.nanoTime();

        NormalizedTranscript transcript = NormalizedTranscript.from(callId, turns);
        String resolvedVersion = (policyVersion == null || policyVersion.isBlank())
                ? policyCatalog.activeVersion()
                : policyVersion.trim();
        List<PolicyDefinition> policies = policyCatalog.getPolicies(resolvedVersion);

        List<PolicyViolation> allViolations = new ArrayList<>();
        for (PolicyDefinition policy : policies) {
            if (!policy.enabled()) {
                continue;
            }
            PolicyEvaluator evaluator = evaluatorsByCategory.get(policy.category());
            if (evaluator == null) {
                throw new IllegalStateException(
                        "No PolicyEvaluator registered for category " + policy.category() + " (policy " + policy.policyId() + ")"
                );
            }
            allViolations.addAll(evaluator.evaluate(policy, transcript));
        }

        List<PolicyViolation> sanitizedViolations = allViolations.stream()
                .map(this::sanitizeViolationText)
                .toList();

        Severity highestSeverity = null;
        boolean escalationRequired = false;
        for (PolicyViolation violation : sanitizedViolations) {
            highestSeverity = Severity.max(highestSeverity, violation.severity());
            if (violation.requiresEscalation()) {
                escalationRequired = true;
            }
        }

        AuditDecision decision = resolveDecision(sanitizedViolations, escalationRequired, highestSeverity);
        String escalationReason = escalationRequired ? buildEscalationReason(sanitizedViolations) : null;
        String summary = buildSummary(decision, resolvedVersion, sanitizedViolations, highestSeverity);
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        return new EvaluationResult(
                resolvedVersion,
                decision,
                escalationRequired,
                escalationReason,
                highestSeverity,
                sanitizedViolations,
                summary,
                durationMs
        );
    }

    private PolicyViolation sanitizeViolationText(PolicyViolation v) {
        String safeEvidence = piiRedactor.redact(v.matchedEvidence());
        String safeExplanation = piiRedactor.redact(v.explanation());
        if (Objects.equals(safeEvidence, v.matchedEvidence()) && Objects.equals(safeExplanation, v.explanation())) {
            return v;
        }
        return new PolicyViolation(
                v.policyId(),
                v.policyVersion(),
                v.category(),
                v.severity(),
                v.speakerRole(),
                v.turnIndex(),
                safeEvidence,
                safeExplanation,
                v.requiresEscalation()
        );
    }

    private AuditDecision resolveDecision(
            List<PolicyViolation> violations,
            boolean escalationRequired,
            Severity highestSeverity
    ) {
        if (violations.isEmpty()) {
            return AuditDecision.PASS;
        }
        if (escalationRequired) {
            return AuditDecision.ESCALATED;
        }
        // Explicitly guarantees CRITICAL (and all non-escalated violations) never yield PASS.
        if (highestSeverity == Severity.CRITICAL) {
            return AuditDecision.FLAGGED;
        }
        return AuditDecision.FLAGGED;
    }

    private String buildEscalationReason(List<PolicyViolation> violations) {
        return violations.stream()
                .filter(PolicyViolation::requiresEscalation)
                .map(v -> v.policyId() + " (" + v.severity() + ")")
                .distinct()
                .collect(Collectors.joining(", ", "Escalation triggered by: ", ""));
    }

    private String buildSummary(
            AuditDecision decision,
            String policyVersion,
            List<PolicyViolation> violations,
            Severity highestSeverity
    ) {
        if (violations.isEmpty()) {
            return "Clean transcript: 0 policy violations detected under policy v" + policyVersion + ".";
        }
        return String.format(
                "Decision %s under policy v%s: %d violation(s) detected (highest severity: %s).",
                decision,
                policyVersion,
                violations.size(),
                highestSeverity
        );
    }
}
