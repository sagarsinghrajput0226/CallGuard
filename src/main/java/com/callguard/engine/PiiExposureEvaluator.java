package com.callguard.engine;

import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.PolicyDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Evaluates PRI-001: Sensitive PII exposure in {@link SpeakerRole#AGENT} utterances
 * using configurable regex patterns, masked-reference exclusions, and Luhn payment card validation.
 */
@Component
public class PiiExposureEvaluator implements PolicyEvaluator {

    private static final Pattern CARD_CANDIDATE_PATTERN = Pattern.compile("\\b(?:\\d[ -]{0,2}){12,18}\\d\\b");

    private final PatternMatchHelper matchHelper;

    public PiiExposureEvaluator(PatternMatchHelper matchHelper) {
        this.matchHelper = matchHelper;
    }

    @Override
    public ViolationCategory supportedCategory() {
        return ViolationCategory.PII_EXPOSURE;
    }

    @Override
    public List<PolicyViolation> evaluate(PolicyDefinition policy, NormalizedTranscript transcript) {
        List<PolicyViolation> violations = new ArrayList<>();
        for (TranscriptTurnInput turn : transcript.agentTurns()) {
            List<PatternMatchHelper.Span> exclusionSpans = matchHelper.findAllSpans(
                    turn.text(),
                    policy.parameters().exclusionPatterns()
            );

            List<PatternMatchHelper.TextMatch> configuredMatches = matchHelper.findAllNonExcludedMatches(
                    turn.text(),
                    policy.parameters().matchPatterns(),
                    policy.parameters().exclusionPatterns()
            );
            for (PatternMatchHelper.TextMatch found : configuredMatches) {
                violations.add(new PolicyViolation(
                        policy.policyId(),
                        policy.policyVersion(),
                        policy.category(),
                        policy.severity(),
                        SpeakerRole.AGENT,
                        turn.turnIndex(),
                        redactNumericSequence(found.matchedText()),
                        String.format(
                                "Agent utterance at turn %d exposed unmasked sensitive PII (%s) under policy %s (v%s).",
                                turn.turnIndex(),
                                redactNumericSequence(found.matchedText()),
                                policy.policyId(),
                                policy.policyVersion()
                        ),
                        policy.requiresEscalation()
                ));
            }

            detectPaymentCardPan(policy, turn, exclusionSpans, configuredMatches)
                    .ifPresent(violations::add);
        }
        return violations;
    }

    private Optional<PolicyViolation> detectPaymentCardPan(
            PolicyDefinition policy,
            TranscriptTurnInput turn,
            List<PatternMatchHelper.Span> exclusionSpans,
            List<PatternMatchHelper.TextMatch> priorMatches
    ) {
        Matcher matcher = CARD_CANDIDATE_PATTERN.matcher(turn.text());
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            if (matchHelper.overlapsAny(start, end, exclusionSpans)) {
                continue;
            }
            boolean overlapsPrior = priorMatches.stream()
                    .anyMatch(prior -> start < prior.end() && prior.start() < end);
            if (overlapsPrior) {
                continue;
            }
            String candidate = matcher.group();
            String digitsOnly = candidate.replaceAll("\\D", "");
            if (digitsOnly.length() >= 13 && digitsOnly.length() <= 19 && passesLuhn(digitsOnly)) {
                String maskedPan = maskPan(digitsOnly);
                return Optional.of(new PolicyViolation(
                        policy.policyId(),
                        policy.policyVersion(),
                        policy.category(),
                        policy.severity(),
                        SpeakerRole.AGENT,
                        turn.turnIndex(),
                        "PAN:" + maskedPan,
                        String.format(
                                "Agent utterance at turn %d exposed a Luhn-valid payment card number (%s) violating policy %s (v%s).",
                                turn.turnIndex(),
                                maskedPan,
                                policy.policyId(),
                                policy.policyVersion()
                        ),
                        policy.requiresEscalation()
                ));
            }
        }
        return Optional.empty();
    }

    static boolean passesLuhn(String digits) {
        int sum = 0;
        boolean alternate = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int n = digits.charAt(i) - '0';
            if (n < 0 || n > 9) {
                return false;
            }
            if (alternate) {
                n *= 2;
                if (n > 9) {
                    n = (n % 10) + 1;
                }
            }
            sum += n;
            alternate = !alternate;
        }
        return sum % 10 == 0;
    }

    private static String maskPan(String digits) {
        int len = digits.length();
        return digits.substring(0, 4) + "*".repeat(Math.max(0, len - 8)) + digits.substring(len - 4);
    }

    private static String redactNumericSequence(String raw) {
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() <= 4) {
            return raw.replaceAll("\\d", "*");
        }
        String tail = digits.substring(digits.length() - 4);
        return "[REDACTED_PII ending in " + tail + "]";
    }
}
