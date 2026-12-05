package com.callguard.invariant;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.ReEvaluateAuditRequest;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.engine.DeterministicPolicyEvaluationEngine;
import com.callguard.engine.EvaluationResult;
import com.callguard.engine.FinancialGuaranteeEvaluator;
import com.callguard.engine.MissingDisclosureEvaluator;
import com.callguard.engine.PatternMatchHelper;
import com.callguard.engine.PiiExposureEvaluator;
import com.callguard.engine.PolicyEvaluationEngine;
import com.callguard.engine.PolicyViolation;
import com.callguard.engine.TranscriptTurnInput;
import com.callguard.engine.CoerciveLanguageEvaluator;
import com.callguard.engine.EscalationFailureEvaluator;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.AuditTranscriptTurn;
import com.callguard.entity.CallAuditRecord;
import com.callguard.entity.PolicyViolationRecord;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.policy.ConfigurablePolicyCatalog;
import com.callguard.policy.DefaultPolicySetFactory;
import com.callguard.repository.CallAuditRepository;
import com.callguard.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class MandatoryDomainInvariantsTest {

    @Autowired
    private CallAuditRepository callAuditRepository;

    @Autowired
    private AuditService auditService;

    private PolicyEvaluationEngine standaloneEngine;

    @BeforeEach
    void setUp() {
        callAuditRepository.deleteAll();
        PatternMatchHelper helper = new PatternMatchHelper();
        standaloneEngine = new DeterministicPolicyEvaluationEngine(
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

    @Test
    void pendingAndFailedAuditsCannotCarryDecisionsAndFailedRequiresReason() {
        CallAuditRecord pending = new CallAuditRecord("call-inv-1", "idem-inv-1", "hash-1", "1.0.0");
        CallAuditRecord savedPending = callAuditRepository.saveAndFlush(pending);
        assertThat(savedPending.getStatus()).isEqualTo(AuditStatus.PENDING);
        assertThat(savedPending.getDecision()).isNull();

        assertThatThrownBy(() -> savedPending.markFailed("   ", 1L))
                .isInstanceOf(IllegalArgumentException.class);

        savedPending.markFailed("Evaluator runtime exception", 3L);
        CallAuditRecord savedFailed = callAuditRepository.saveAndFlush(savedPending);
        assertThat(savedFailed.getStatus()).isEqualTo(AuditStatus.FAILED);
        assertThat(savedFailed.getDecision()).isNull();
        assertThat(savedFailed.getFailureReason()).isEqualTo("Evaluator runtime exception");
    }

    @Test
    void completedAuditRequiresDecisionAndEscalationRequiresEscalatedDecision() {
        CallAuditRecord escalating = new CallAuditRecord("call-inv-2", "idem-inv-2", "hash-2", "1.0.0");
        escalating.addViolation(new PolicyViolationRecord(
                "ESC-001", "1.0.0", ViolationCategory.ESCALATION_REQUIRED,
                Severity.HIGH, SpeakerRole.AGENT, 1, "transfer me", "Unhandled escalation", true
        ));

        assertThatThrownBy(() -> escalating.markCompleted(AuditDecision.FLAGGED, true, "Escalation needed", "Summary", 2L))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new EvaluationResult(
                "1.0.0", AuditDecision.FLAGGED, true, "Escalation needed", Severity.HIGH, List.of(), "Summary", 2L
        )).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new EvaluationResult(
                "1.0.0", AuditDecision.PASS, false, null, Severity.CRITICAL, List.of(), "Summary", 2L
        )).isInstanceOf(IllegalStateException.class);

        escalating.markCompleted(AuditDecision.ESCALATED, true, "Escalation needed", "Summary", 2L);
        CallAuditRecord saved = callAuditRepository.saveAndFlush(escalating);
        assertThat(saved.getStatus()).isEqualTo(AuditStatus.COMPLETED);
        assertThat(saved.getDecision()).isEqualTo(AuditDecision.ESCALATED);
    }

    @Test
    void cleanNonEscalatingAndEscalatingResultsMapToPassFlaggedAndEscalated() {
        EvaluationResult clean = standaloneEngine.evaluate("inv-clean", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "I am an automated assistant. This call may be recorded.", 1)
        ));
        assertThat(clean.decision()).isEqualTo(AuditDecision.PASS);

        EvaluationResult nonEscalating = standaloneEngine.evaluate("inv-flagged", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "Hello, how can I help with your loan today?", 1)
        ));
        assertThat(nonEscalating.escalationRequired()).isFalse();
        assertThat(nonEscalating.decision()).isEqualTo(AuditDecision.FLAGGED);

        EvaluationResult escalating = standaloneEngine.evaluate("inv-escalated", List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "I am an automated assistant. This call may be recorded.", 1),
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "I want to speak to a human supervisor right now.", 4),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "No, let me pitch you a credit card first.", 8)
        ));
        assertThat(escalating.escalationRequired()).isTrue();
        assertThat(escalating.decision()).isEqualTo(AuditDecision.ESCALATED);
    }

    @Test
    void evaluationIsDeterministicAcrossRepeatedExecutions() {
        List<TranscriptTurnInput> turns = List.of(
                new TranscriptTurnInput(0, SpeakerRole.AGENT, "Automated voice assistant speaking.", 1),
                new TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "My SSN is 123-45-6789 and I suspect fraud.", 5),
                new TranscriptTurnInput(2, SpeakerRole.AGENT, "I guarantee 12% returns and your SSN 123-45-6789 is safe.", 10)
        );

        EvaluationResult baseline = standaloneEngine.evaluate("inv-det", turns, "1.0.0");
        for (int i = 0; i < 20; i++) {
            EvaluationResult run = standaloneEngine.evaluate("inv-det", turns, "1.0.0");
            assertThat(run.decision()).isEqualTo(baseline.decision());
            assertThat(run.highestSeverity()).isEqualTo(baseline.highestSeverity());
            assertThat(run.escalationRequired()).isEqualTo(baseline.escalationRequired());
            assertThat(run.violations()).containsExactlyElementsOf(baseline.violations());
            assertThat(run.violations())
                    .extracting(PolicyViolation::turnIndex)
                    .containsExactlyElementsOf(baseline.violations().stream().map(PolicyViolation::turnIndex).toList());
        }
    }

    @Test
    void storedTranscriptTurnsPreserveCanonicalTurnOrderingAcrossPersistenceAndReEvaluation() {
        AuditCallRequest outOfOrderRequest = new AuditCallRequest(
                "call-order-1",
                "idem-order-1",
                "1.0.0",
                "agent-order",
                "support",
                null,
                List.of(
                        new TranscriptTurnDto(10, SpeakerRole.AGENT, "Thank you for calling.", 20),
                        new TranscriptTurnDto(2, SpeakerRole.CUSTOMER, "Are returns guaranteed?", 6),
                        new TranscriptTurnDto(7, SpeakerRole.AGENT, "Returns are not guaranteed and are subject to terms.", 12),
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "Automated voice assistant: this call may be recorded.", 1)
                )
        );

        AuditDetailDto created = auditService.auditCall(outOfOrderRequest);
        assertThat(created.turns())
                .extracting(TranscriptTurnDto::turnIndex)
                .containsExactly(0, 2, 7, 10);

        List<AuditTranscriptTurn> dbTurns = callAuditRepository.findTurnsByAuditId(created.id());
        assertThat(dbTurns)
                .extracting(AuditTranscriptTurn::getTurnIndex)
                .containsExactly(0, 2, 7, 10);

        AuditDetailDto reEvaluated = auditService.reEvaluate(created.id(), new ReEvaluateAuditRequest("1.0.0", "idem-order-reeval"));
        assertThat(reEvaluated.turns())
                .extracting(TranscriptTurnDto::turnIndex)
                .containsExactly(0, 2, 7, 10);
    }
}
