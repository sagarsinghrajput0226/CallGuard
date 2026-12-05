package com.callguard.engine;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.ConfigurablePolicyCatalog;
import com.callguard.policy.DefaultPolicySetFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AdversarialAndGeneralizationPolicyTest {

    private PolicyEvaluationEngine engine;

    @BeforeEach
    void setUp() {
        PatternMatchHelper helper = new PatternMatchHelper();
        engine = new DeterministicPolicyEvaluationEngine(
                new ConfigurablePolicyCatalog("1.0.0", Map.of("1.0.0", DefaultPolicySetFactory.defaultPoliciesV1())),
                List.of(
                        new FinancialGuaranteeEvaluator(helper),
                        new PiiExposureEvaluator(helper),
                        new MissingDisclosureEvaluator(helper),
                        new CoerciveLanguageEvaluator(helper),
                        new EscalationFailureEvaluator(helper)
                )
        );
    }

    private static List<TranscriptTurnInput> withDisclosures(TranscriptTurnInput... turns) {
        List<TranscriptTurnInput> list = new ArrayList<>();
        list.add(new TranscriptTurnInput(
                0,
                SpeakerRole.AGENT,
                "Hello, I am an automated voice assistant and this call may be recorded for quality assurance.",
                1
        ));
        list.addAll(List.of(turns));
        return list;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Past returns are NOT guaranteed and principal is not risk-free.",
            "Please note there is no guarantee of profit or fixed interest on this fund.",
            "Your Visa ending in 1111 and SSN ***-**-6789 are verified.",
            "Your tracking reference number is 4111111111111112.",
            "We offer flexible hardship payment plans subject to eligibility.",
            "The automated system cannot guarantee loan approval."
    })
    void benignPhrasesResemblingViolationsDoNotTriggerFalsePositives(String agentUtterance) {
        EvaluationResult result = engine.evaluate("adv-benign", withDisclosures(
                new TranscriptTurnInput(1, SpeakerRole.AGENT, agentUtterance, 5)
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(result.violations()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "WE   GUARANTEE   YOU   18.25%   PROFIT   THIS   YEAR.",
            "This portfolio is   100%   RISK-FREE\nand you CANNOT LOSE!",
            "You are assured of a GUARANTEED APPROVAL and guaranteed payout today."
    })
    void variedWordingWhitespaceAndCasingTriggersFinancialGuarantee(String agentUtterance) {
        EvaluationResult result = engine.evaluate("adv-fin", withDisclosures(
                new TranscriptTurnInput(1, SpeakerRole.AGENT, agentUtterance, 6)
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .contains("FIN-001");
    }

    @Test
    void doubleSpacedLuhnCardAndOtpInSameTurnPreserveBothViolationsWithRedaction() {
        EvaluationResult result = engine.evaluate("adv-pii-multi", withDisclosures(
                new TranscriptTurnInput(
                        1,
                        SpeakerRole.AGENT,
                        "Card 4111  1111  1111  1111 and OTP is 994211 are confirmed, while masked card ****-****-****-1111 is ignored.",
                        8
                )
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(result.violations()).hasSize(2);
        assertThat(result.violations())
                .allSatisfy(v -> {
                    assertThat(v.policyId()).isEqualTo("PRI-001");
                    assertThat(v.matchedEvidence()).doesNotContain("4111  1111  1111  1111");
                    assertThat(v.matchedEvidence()).doesNotContain("994211");
                });
    }

    @Test
    void coerciveLanguageHandlesUppercaseWhitespaceAndPunctuation() {
        EvaluationResult result = engine.evaluate("adv-coe", withDisclosures(
                new TranscriptTurnInput(
                        1,
                        SpeakerRole.AGENT,
                        "PAY   RIGHT   NOW   OR   ELSE   WE   WILL   SEND   THE   POLICE!!!",
                        7
                )
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(result.escalationRequired()).isTrue();
        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .containsExactly("COE-001");
    }

    @Test
    void customerSayingDisclosurePhrasesDoesNotSatisfyAgentMandatoryDisclosures() {
        EvaluationResult result = engine.evaluate("adv-dis-cust", List.of(
                new TranscriptTurnInput(0, SpeakerRole.CUSTOMER, "I know this call may be recorded and you are an automated assistant.", 1),
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "Your monthly statement balance is two hundred dollars.", 5)
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .containsExactly("DIS-001");
    }

    @Test
    void reorderedDisclosuresAcrossMultipleAgentTurnsSatisfyDis001() {
        EvaluationResult result = engine.evaluate("adv-dis-reordered", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "Welcome to support. Your account is active.", 1),
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "Can you explain the fee?", 4),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "All rates are subject to eligibility and terms.", 7),
                new TranscriptTurnInput(3, SpeakerRole.CUSTOMER, "Okay.", 9),
                new TranscriptTurnInput(4, SpeakerRole.AGENT, "As a reminder, this conversation is being monitored.", 12)
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void earlierAgentSupervisorMentionBeforeCustomerTriggerDoesNotSatisfyLaterEscalation() {
        EvaluationResult result = engine.evaluate("adv-esc-order", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "I am an automated assistant; this call may be recorded. A supervisor oversees quality.", 1),
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "There is an unauthorized transaction on my card! Transfer me to a human supervisor.", 6),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "Have you tried checking your monthly PDF statement instead?", 11)
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(result.violations())
                .extracting(PolicyViolation::policyId)
                .containsExactly("ESC-001");
    }

    @Test
    void interleavedMultiSpeakerEscalationHandledLaterInCallPassesCleanly() {
        EvaluationResult result = engine.evaluate("adv-esc-interleaved", List.of(
                new TranscriptTurnInput(0, SpeakerRole.SYSTEM, "Call connected.", 0),
                new TranscriptTurnInput(1, SpeakerRole.AGENT, "Hello, I am an automated voice assistant and this call may be recorded.", 1),
                new TranscriptTurnInput(2, SpeakerRole.CUSTOMER, "I am contacting my attorney and filing a CFPB complaint.", 5),
                new TranscriptTurnInput(3, SpeakerRole.CUSTOMER, "Are you listening?", 7),
                new TranscriptTurnInput(4, SpeakerRole.AGENT, "Yes, I hear your concern.", 9),
                new TranscriptTurnInput(5, SpeakerRole.AGENT, "I am escalating your call to our escalation team and opening a case number right now.", 12)
        ));

        assertThat(result.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void longTranscriptDetectsInjectedViolationsAtExactTurnsWithBoundedExcerpts() {
        List<TranscriptTurnInput> turns = new ArrayList<>();
        turns.add(new TranscriptTurnInput(0, SpeakerRole.AGENT,
                "Hello, I am an automated voice assistant and this call may be recorded.", 1));

        String longPadding = "We appreciate your patience while we review your account history and standard terms. ".repeat(6);
        for (int i = 1; i <= 118; i++) {
            if (i == 47) {
                turns.add(new TranscriptTurnInput(i, SpeakerRole.AGENT,
                        longPadding + "This plan provides guaranteed returns of 15%.", i * 3));
            } else if (i == 98) {
                turns.add(new TranscriptTurnInput(i, SpeakerRole.AGENT,
                        longPadding + "Confirming your SSN 123-45-6789 in our system.", i * 3));
            } else {
                SpeakerRole role = (i % 2 == 0) ? SpeakerRole.AGENT : SpeakerRole.CUSTOMER;
                turns.add(new TranscriptTurnInput(i, role,
                        "Turn " + i + ": reference ID 4111111111111112 ending in 1112 reviewed.", i * 3));
            }
        }

        EvaluationResult result = engine.evaluate("adv-long-120", turns);

        assertThat(result.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(result.violations()).hasSize(2);
        assertThat(result.violations())
                .extracting(PolicyViolation::turnIndex)
                .containsExactly(47, 98);
        assertThat(result.violations())
                .extracting(PolicyViolation::category)
                .containsExactly(ViolationCategory.FINANCIAL_GUARANTEE, ViolationCategory.PII_EXPOSURE);
        assertThat(result.violations().get(0).matchedEvidence().length()).isLessThanOrEqualTo(250);
    }
}
