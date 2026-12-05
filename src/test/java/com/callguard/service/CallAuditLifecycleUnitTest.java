package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.engine.EvaluationResult;
import com.callguard.engine.PolicyEvaluationEngine;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.SpeakerRole;
import com.callguard.exception.AuditEvaluationException;
import com.callguard.policy.ConfigurablePolicyCatalog;
import com.callguard.policy.DefaultPolicySetFactory;
import com.callguard.policy.PolicyCatalog;
import com.callguard.repository.CallAuditRepository;
import com.callguard.service.AuditTransactionHelper.ReservationState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CallAuditLifecycleUnitTest {

    @Mock
    private PolicyEvaluationEngine evaluationEngine;

    @Mock
    private CallAuditRepository callAuditRepository;

    @Mock
    private AuditTransactionHelper txHelper;

    private CallAuditService auditService;
    private RequestHashCalculator hashCalculator;

    @BeforeEach
    void setUp() {
        PolicyCatalog catalog = new ConfigurablePolicyCatalog(
                "1.0.0",
                Map.of("1.0.0", DefaultPolicySetFactory.defaultPoliciesV1())
        );
        hashCalculator = new RequestHashCalculator();
        auditService = new CallAuditService(
                evaluationEngine,
                catalog,
                callAuditRepository,
                txHelper,
                hashCalculator,
                new AuditMapper()
        );
    }

    private static AuditCallRequest sampleRequest(String callId, String key) {
        return new AuditCallRequest(
                callId,
                key,
                "1.0.0",
                "agent-1",
                "queue-a",
                Instant.parse("2026-12-05T10:00:00Z"),
                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT, "This call may be recorded, I am an automated assistant.", 1))
        );
    }

    @Test
    void failedEvaluationMarksAuditFailedAndNeverReturnsPass() {
        UUID auditId = UUID.randomUUID();
        AuditCallRequest request = sampleRequest("call-eval-fail", "idem-eval-fail");
        String hash = hashCalculator.hashAuditRequest(request, "1.0.0");

        when(txHelper.reserveOrFindAudit(any()))
                .thenReturn(new ReservationState(auditId, hash, AuditStatus.PENDING, true));
        when(evaluationEngine.evaluate(any(), any(), eq("1.0.0")))
                .thenThrow(new IllegalStateException("Simulated regex engine failure"));

        assertThatThrownBy(() -> auditService.auditCall(request))
                .isInstanceOf(AuditEvaluationException.class)
                .hasMessageContaining("Simulated regex engine failure");

        verify(txHelper).markAuditFailed(eq(auditId), org.mockito.ArgumentMatchers.contains("Simulated regex engine failure"), anyLong());
    }

    @Test
    void persistenceFailureDuringFinalizationMarksAuditFailedAndPropagatesError() {
        UUID auditId = UUID.randomUUID();
        AuditCallRequest request = sampleRequest("call-db-fail", "idem-db-fail");
        String hash = hashCalculator.hashAuditRequest(request, "1.0.0");

        when(txHelper.reserveOrFindAudit(any()))
                .thenReturn(new ReservationState(auditId, hash, AuditStatus.PENDING, true));
        when(evaluationEngine.evaluate(any(), any(), eq("1.0.0")))
                .thenReturn(new EvaluationResult("1.0.0", AuditDecision.PASS, false, null, null, List.of(), "Clean", 2L));
        when(txHelper.finalizeCompletedAudit(eq(auditId), any(), anyLong(), any()))
                .thenThrow(new DataAccessResourceFailureException("Simulated H2 disk write failure"));

        assertThatThrownBy(() -> auditService.auditCall(request))
                .isInstanceOf(AuditEvaluationException.class)
                .hasMessageContaining("Simulated H2 disk write failure");

        verify(txHelper).markAuditFailed(eq(auditId), org.mockito.ArgumentMatchers.contains("Simulated H2 disk write failure"), anyLong());
    }

    @Test
    void handlesDatabaseUniqueConstraintRaceByLoadingCommittedWinner() {
        UUID winnerId = UUID.randomUUID();
        AuditCallRequest request = sampleRequest("call-race", "idem-race-key");
        String hash = hashCalculator.hashAuditRequest(request, "1.0.0");

        when(txHelper.reserveOrFindAudit(any()))
                .thenThrow(new DataIntegrityViolationException("Simulated concurrent unique key violation"));
        when(txHelper.findExistingByIdempotencyKey("idem-race-key"))
                .thenReturn(new ReservationState(winnerId, hash, AuditStatus.COMPLETED, false));

        AuditDetailDto expected = new AuditDetailDto(
                winnerId,
                "call-race",
                "idem-race-key",
                "1.0.0",
                null,
                false,
                null,
                "agent-1",
                "queue-a",
                request.callTimestamp(),
                AuditStatus.COMPLETED,
                AuditDecision.PASS,
                false,
                null,
                null,
                0,
                "Clean",
                null,
                1L,
                Instant.now(),
                Instant.now(),
                true,
                List.of(),
                request.turns()
        );
        when(txHelper.loadAuditDetail(winnerId, true)).thenReturn(expected);

        AuditDetailDto actual = auditService.auditCall(request);

        assertThat(actual.id()).isEqualTo(winnerId);
        assertThat(actual.idempotentReplay()).isTrue();
        assertThat(actual.decision()).isEqualTo(AuditDecision.PASS);
    }
}
