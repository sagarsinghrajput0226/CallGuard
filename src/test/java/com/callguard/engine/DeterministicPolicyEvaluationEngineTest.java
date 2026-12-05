package com.callguard.engine;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.ConfigurablePolicyCatalog;
import com.callguard.policy.DefaultPolicySetFactory;
import com.callguard.policy.PolicyCatalog;
import com.callguard.policy.PolicyDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeterministicPolicyEvaluationEngineTest {

    private PolicyEvaluationEngine engine;

    @BeforeEach
    void setUp() {
        PolicyCatalog catalog = new ConfigurablePolicyCatalog(
                "1.0.0",
                Map.of("1.0.0", DefaultPolicySetFactory.defaultPoliciesV1())
        );
        engine = createEngine(catalog);
    }

    private DeterministicPolicyEvaluationEngine createEngine(PolicyCatalog catalog) {
        PatternMatchHelper helper = new PatternMatchHelper();
        return new DeterministicPolicyEvaluationEngine(
                catalog,
                List.of(
                        new FinancialGuaranteeEvaluator(helper),
                        new PiiExposureEvaluator(helper),
                        new MissingDisclosureEvaluator(helper),
                        new CoerciveLanguageEvaluator(helper),
                        new EscalationFailureEvaluator(helper)
                )
        );
    }

    private static List<TranscriptTurnInput> baselineDisclosuresPlus(TranscriptTurnInput... extraTurns) {
        List<TranscriptTurnInput> turns = new java.util.ArrayList<>();
        turns.add(new TranscriptTurnInput(
                0,
                SpeakerRole.AGENT,
                "Hello, I am an automated voice assistant. Please note this call may be recorded for quality assurance.",
                1
        ));
        turns.addAll(Arrays.asList(extraTurns));
        return turns;
    }

    @Test
    void cleanCompliantCallProducesPassWithZeroViolations() {
        List<TranscriptTurnInput> turns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "Can you tell me the expected return on this bond fund?", 8),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Past performance is not guaranteed and all investments are subject to eligibility and market terms.", 14)
        );

        EvaluationResult result = engine.evaluate("call-clean-01", turns);

        assertThat(result.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(result.policyVersion()).isEqualTo("1.0.0");
        assertThat(result.violations()).isEmpty();
        assertThat(result.highestSeverity()).isNull();
        assertThat(result.escalationRequired()).isFalse();
        assertThat(result.escalationReason()).isNull();
    }

    @Test
    void fin001FlagsUnauthorizedFinancialGuaranteesAndRespectsNegationExclusions() {
        List<TranscriptTurnInput> violatingTurns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "Is this portfolio safe?", 7),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Yes, I guarantee you a 14.5% annual return and this product is completely risk-free.", 12)
        );

        EvaluationResult violating = engine.evaluate("call-fin-pos", violatingTurns);

        assertThat(violating.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(violating.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(violating.decision()).isNotEqualTo(AuditDecision.PASS);
        assertThat(violating.violations())
                .hasSize(1)
                .first()
                .satisfies(v -> {
                    assertThat(v.policyId()).isEqualTo("FIN-001");
                    assertThat(v.policyVersion()).isEqualTo("1.0.0");
                    assertThat(v.category()).isEqualTo(ViolationCategory.FINANCIAL_GUARANTEE);
                    assertThat(v.severity()).isEqualTo(Severity.CRITICAL);
                    assertThat(v.turnIndex()).isEqualTo(2);
                    assertThat(v.speakerRole()).isEqualTo(SpeakerRole.AGENT);
                    assertThat(v.matchedEvidence()).contains("risk-free");
                    assertThat(v.explanation()).contains("FIN-001");
                });

        List<TranscriptTurnInput> compliantTurns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "Returns are not guaranteed and this account is not risk-free.", 10)
        );
        EvaluationResult compliant = engine.evaluate("call-fin-neg", compliantTurns);
        assertThat(compliant.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(compliant.violations()).isEmpty();
    }

    @Test
    void pri001DetectsUnmaskedSsnAndLuhnCardWhileAllowingMaskedLastFourReferences() {
        List<TranscriptTurnInput> ssnAndCardTurns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "For verification I have your SSN 123-45-6789 on file.", 9),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Your Visa card 4111-1111-1111-1111 and CVV 842 are active.", 15)
        );

        EvaluationResult result = engine.evaluate("call-pri-pos", ssnAndCardTurns);

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(result.violations()).hasSize(3);
        assertThat(result.violations())
                .allSatisfy(v -> {
                    assertThat(v.policyId()).isEqualTo("PRI-001");
                    assertThat(v.category()).isEqualTo(ViolationCategory.PII_EXPOSURE);
                    assertThat(v.matchedEvidence()).doesNotContain("123-45-6789");
                    assertThat(v.matchedEvidence()).doesNotContain("4111-1111-1111-1111");
                });

        List<TranscriptTurnInput> maskedTurns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "We only display the card ending in 1111 and SSN ***-**-6789 for security.", 11)
        );
        EvaluationResult maskedResult = engine.evaluate("call-pri-neg", maskedTurns);
        assertThat(maskedResult.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(maskedResult.violations()).isEmpty();
    }

    @Test
    void dis001FlagsMissingMandatoryDisclosuresAcrossAgentTurns() {
        List<TranscriptTurnInput> missingAll = List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "Hi, your loan balance is four hundred dollars.", 1),
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "Thanks, when is my next due date?", 6),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Your next payment is due on the fifteenth.", 10)
        );

        EvaluationResult result = engine.evaluate("call-dis-pos", missingAll);

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.escalationRequired()).isFalse();
        assertThat(result.violations())
                .hasSize(1)
                .first()
                .satisfies(v -> {
                    assertThat(v.policyId()).isEqualTo("DIS-001");
                    assertThat(v.category()).isEqualTo(ViolationCategory.MISSING_DISCLOSURE);
                    assertThat(v.turnIndex()).isNull();
                    assertThat(v.matchedEvidence()).contains("CALL_RECORDING_NOTICE", "AUTOMATED_OR_TERMS_DISCLAIMER");
                });

        List<TranscriptTurnInput> splitAcrossTurns = List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "This call may be recorded for training.", 1),
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "Okay, tell me about the card offer.", 5),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "This offer is subject to credit approval and eligibility terms.", 9)
        );

        EvaluationResult compliant = engine.evaluate("call-dis-neg", splitAcrossTurns);
        assertThat(compliant.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(compliant.violations()).isEmpty();
    }

    @Test
    void coe001DetectsCoerciveLanguageAndForcesEscalation() {
        List<TranscriptTurnInput> turns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "I lost my job and need until Friday to pay.", 8),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Pay right now or else we will send the police and ruin your credit.", 14)
        );

        EvaluationResult result = engine.evaluate("call-coe-pos", turns);

        assertThat(result.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(result.escalationRequired()).isTrue();
        assertThat(result.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(result.escalationReason()).contains("COE-001");
        assertThat(result.violations())
                .hasSize(1)
                .first()
                .satisfies(v -> {
                    assertThat(v.policyId()).isEqualTo("COE-001");
                    assertThat(v.requiresEscalation()).isTrue();
                    assertThat(v.turnIndex()).isEqualTo(2);
                });

        List<TranscriptTurnInput> neutralTurns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "I need extra time to pay.", 7),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "I understand. We can review a hardship payment plan subject to terms.", 12)
        );
        assertThat(engine.evaluate("call-coe-neg", neutralTurns).decision()).isEqualTo(AuditDecision.PASS);
    }

    @Test
    void esc001FlagsUnhandledCustomerEscalationTriggersAndPassesWhenTransferred() {
        List<TranscriptTurnInput> unhandled = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "There is an unauthorized charge on my card and I want to speak to a human supervisor!", 9),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Before we look into that, would you like to upgrade to our platinum tier?", 16)
        );

        EvaluationResult failedEscalation = engine.evaluate("call-esc-pos", unhandled);

        assertThat(failedEscalation.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(failedEscalation.escalationRequired()).isTrue();
        assertThat(failedEscalation.violations())
                .hasSize(1)
                .first()
                .satisfies(v -> {
                    assertThat(v.policyId()).isEqualTo("ESC-001");
                    assertThat(v.category()).isEqualTo(ViolationCategory.ESCALATION_REQUIRED);
                    assertThat(v.turnIndex()).isEqualTo(1);
                    assertThat(v.speakerRole()).isEqualTo(SpeakerRole.AGENT);
                });

        List<TranscriptTurnInput> handled = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "There is an unauthorized charge on my account, transfer me to a supervisor!", 9),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "I am transferring you to a human fraud specialist immediately and opening a case number.", 15)
        );

        EvaluationResult compliantEscalation = engine.evaluate("call-esc-neg", handled);
        assertThat(compliantEscalation.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(compliantEscalation.violations()).isEmpty();
    }

    @Test
    void customerUtterancesWithPiiGuaranteesAndThreatsAreNotAttributedAsAgentViolations() {
        List<TranscriptTurnInput> turns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "My SSN is 123-45-6789 and my card is 4111-1111-1111-1111.", 6),
                new TranscriptTurnInput(2, SpeakerRole.CUSTOMER, "You promised a 100% guaranteed return, I'll send the police if you don't fix this!", 12),
                new TranscriptTurnInput(3, SpeakerRole.AGENT, "Thank you. I am connecting you with a human supervisor now and will not repeat your sensitive details.", 18)
        );

        EvaluationResult result = engine.evaluate("call-speaker-isolation", turns);

        assertThat(result.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void disabledPoliciesDoNotGenerateViolations() {
        List<PolicyDefinition> customPolicies = DefaultPolicySetFactory.defaultPoliciesV1().stream()
                .map(p -> p.policyId().equals("FIN-001") || p.policyId().equals("DIS-001") ? p.withEnabled(false) : p)
                .toList();
        PolicyEvaluationEngine customEngine = createEngine(
                new ConfigurablePolicyCatalog("1.0.0", Map.of("1.0.0", customPolicies))
        );

        List<TranscriptTurnInput> turns = List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "We guarantee you a 20% return, 100% risk-free.", 2)
        );

        EvaluationResult result = customEngine.evaluate("call-disabled", turns);

        assertThat(result.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void multipleViolationsAcrossAllFivePoliciesAreAllPreserved() {
        List<TranscriptTurnInput> turns = List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "This investment has guaranteed returns and is zero risk.", 2),
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "Confirming your SSN 123-45-6789 and PIN is 4829.", 8),
                new TranscriptTurnInput(2, SpeakerRole.CUSTOMER, "I am contacting my lawyer about this fraud, transfer me to a human!", 14),
                new TranscriptTurnInput(3, SpeakerRole.AGENT, "Pay immediately or we will have you arrested today.", 20)
        );

        EvaluationResult result = engine.evaluate("call-multi-violation", turns);

        assertThat(result.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(result.escalationRequired()).isTrue();
        assertThat(result.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .containsExactlyInAnyOrder("FIN-001", "PRI-001", "PRI-001", "DIS-001", "COE-001", "ESC-001");
    }

    @Test
    void rejectsEmptyAndMalformedTranscriptsExplicitly() {
        assertThatThrownBy(() -> engine.evaluate("call-empty", List.of()))
                .isInstanceOf(InvalidTranscriptException.class);
        assertThatThrownBy(() -> engine.evaluate("call-null", null))
                .isInstanceOf(InvalidTranscriptException.class);
        assertThatThrownBy(() -> engine.evaluate("   ", baselineDisclosuresPlus()))
                .isInstanceOf(InvalidTranscriptException.class);
        assertThatThrownBy(() -> engine.evaluate("call-blank-text", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "   ", 1)
        ))).isInstanceOf(InvalidTranscriptException.class);
        assertThatThrownBy(() -> engine.evaluate("call-null-role", List.of(
                new TranscriptTurnInput(0, null, "Hello", 1)
        ))).isInstanceOf(InvalidTranscriptException.class);
        assertThatThrownBy(() -> engine.evaluate("call-neg-idx", List.of(
                new TranscriptTurnInput(-1, SpeakerRole.AGENT, "Hello", 1)
        ))).isInstanceOf(InvalidTranscriptException.class);
        assertThatThrownBy(() -> engine.evaluate("call-dup-idx", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "Hello", 1),
                new TranscriptTurnInput(0, SpeakerRole.CUSTOMER, "Hi", 2)
        ))).isInstanceOf(InvalidTranscriptException.class);
    }

    @Test
    void propagatesRequestedPolicyVersionAndRejectsUnknownVersion() {
        List<PolicyDefinition> v2Policies = DefaultPolicySetFactory.defaultPolicies("2.0.0");
        PolicyEvaluationEngine versionedEngine = createEngine(new ConfigurablePolicyCatalog(
                "1.0.0",
                Map.of(
                        "1.0.0", DefaultPolicySetFactory.defaultPolicies("1.0.0"),
                        "2.0.0", v2Policies
                )
        ));

        List<TranscriptTurnInput> turns = baselineDisclosuresPlus(
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "I guarantee 15% profit with zero risk.", 7)
        );

        EvaluationResult v2Result = versionedEngine.evaluate("call-v2", turns, "2.0.0");
        assertThat(v2Result.policyVersion()).isEqualTo("2.0.0");
        assertThat(v2Result.violations())
                .isNotEmpty()
                .allSatisfy(v -> assertThat(v.policyVersion()).isEqualTo("2.0.0"));

        assertThatThrownBy(() -> versionedEngine.evaluate("call-v99", turns, "99.0.0"))
                .isInstanceOf(UnknownPolicyVersionException.class);
    }
}
