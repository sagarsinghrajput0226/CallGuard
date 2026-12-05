package com.callguard.engine;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.ConfigurablePolicyCatalog;
import com.callguard.policy.DefaultPolicySetFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PiiExcerptRedactionTest {

    private PolicyEvaluationEngine engine;

    @BeforeEach
    void setUp() {
        PatternMatchHelper helper = new PatternMatchHelper();
        PiiRedactor redactor = new PiiRedactor();
        engine = new DeterministicPolicyEvaluationEngine(
                new ConfigurablePolicyCatalog("1.0.0", Map.of("1.0.0", DefaultPolicySetFactory.defaultPoliciesV1())),
                List.of(
                        new FinancialGuaranteeEvaluator(helper, redactor),
                        new PiiExposureEvaluator(helper),
                        new MissingDisclosureEvaluator(helper),
                        new CoerciveLanguageEvaluator(helper, redactor),
                        new EscalationFailureEvaluator(helper, redactor)
                ),
                redactor
        );
    }

    private static TranscriptTurnInput compliantOpeningTurn() {
        return new TranscriptTurnInput(
                0,
                SpeakerRole.AGENT,
                "Hello, I am an automated voice assistant and this call may be recorded.",
                1
        );
    }

    @Test
    void financialGuaranteeContainingSsnRedactsSsnInFin001ExcerptWithoutChangingDecision() {
        EvaluationResult result = engine.evaluate("pii-fin-01", List.of(
                compliantOpeningTurn(),
                new TranscriptTurnInput(
                        1,
                        SpeakerRole.AGENT,
                        "Your loan approval is 100% guaranteed and we verified your SSN 123-45-6789 on file.",
                        6
                )
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(result.escalationRequired()).isFalse();

        PolicyViolation finViolation = result.violations().stream()
                .filter(v -> v.policyId().equals("FIN-001"))
                .findFirst()
                .orElseThrow();

        assertThat(finViolation.category()).isEqualTo(ViolationCategory.FINANCIAL_GUARANTEE);
        assertThat(finViolation.severity()).isEqualTo(Severity.CRITICAL);
        assertThat(finViolation.matchedEvidence()).doesNotContain("123-45-6789");
        assertThat(finViolation.matchedEvidence()).contains("100% guaranteed", "***-**-6789");
        assertThat(finViolation.explanation()).doesNotContain("123-45-6789");

        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .containsExactlyInAnyOrder("FIN-001", "PRI-001");
    }

    @Test
    void coerciveSentenceContainingPiiRedactsAllPiiInCoe001Excerpt() {
        EvaluationResult result = engine.evaluate("pii-coe-01", List.of(
                compliantOpeningTurn(),
                new TranscriptTurnInput(
                        1,
                        SpeakerRole.AGENT,
                        "Pay right now or else we will seize your account number 9876543210 and card 4111-1111-1111-1111, CVV 842!",
                        7
                )
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(result.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(result.escalationRequired()).isTrue();

        PolicyViolation coeViolation = result.violations().stream()
                .filter(v -> v.policyId().equals("COE-001"))
                .findFirst()
                .orElseThrow();

        assertThat(coeViolation.category()).isEqualTo(ViolationCategory.COERCIVE_LANGUAGE);
        assertThat(coeViolation.requiresEscalation()).isTrue();
        assertThat(coeViolation.matchedEvidence())
                .doesNotContain("9876543210", "4111-1111-1111-1111", "842")
                .contains("Pay right now or else", "4111********1111", "[REDACTED");
        assertThat(coeViolation.explanation())
                .doesNotContain("9876543210", "4111-1111-1111-1111", "842");
    }

    @Test
    void escalationFailureContainingCustomerSsnRedactsSsnInEsc001ExcerptWhilePreservingSpeakerIsolation() {
        EvaluationResult result = engine.evaluate("pii-esc-01", List.of(
                compliantOpeningTurn(),
                new TranscriptTurnInput(
                        1,
                        SpeakerRole.CUSTOMER,
                        "My SSN is 123-45-6789 and there is fraud on my account, transfer me to a supervisor!",
                        5
                ),
                new TranscriptTurnInput(
                        2,
                        SpeakerRole.AGENT,
                        "Let me pitch our rewards card first.",
                        9
                )
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .containsExactly("ESC-001");

        PolicyViolation escViolation = result.violations().getFirst();
        assertThat(escViolation.matchedEvidence()).doesNotContain("123-45-6789");
        assertThat(escViolation.matchedEvidence()).contains("***-**-6789", "supervisor");
        assertThat(escViolation.explanation()).doesNotContain("123-45-6789");
    }

    @Test
    void piiExposureEvaluatorContinuesDetectingAllPiiAndLeavingNonLuhnReferencesUntouched() {
        EvaluationResult result = engine.evaluate("pii-pri-01", List.of(
                compliantOpeningTurn(),
                new TranscriptTurnInput(
                        1,
                        SpeakerRole.AGENT,
                        "Your SSN 123-45-6789, Visa 4111-1111-1111-1111, and PIN 4829 are verified; order 4111111111111112 is pending.",
                        8
                )
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.violations()).hasSize(3);
        assertThat(result.violations())
                .allSatisfy(v -> {
                    assertThat(v.policyId()).isEqualTo("PRI-001");
                    assertThat(v.matchedEvidence()).doesNotContain("123-45-6789", "4111-1111-1111-1111", "4829");
                });
    }
}
