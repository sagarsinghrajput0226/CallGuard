package com.callguard.service;

import com.callguard.dto.AnalyticsSummaryDto;
import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.BulkAuditRequest;
import com.callguard.dto.BulkAuditResponseDto;
import com.callguard.dto.BulkItemOutcomeStatus;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.BulkBatchStatus;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import com.callguard.service.AuditTransactionHelper.ReservationCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class BulkAndAnalyticsServiceIntegrationTest {

    @Autowired
    private BulkAuditService bulkAuditService;

    @Autowired
    private AnalyticsService analyticsService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private CallAuditRepository callAuditRepository;

    @Autowired
    private BulkAuditBatchRepository bulkAuditBatchRepository;

    @Autowired
    private AuditTransactionHelper txHelper;

    @BeforeEach
    void cleanDb() {
        callAuditRepository.deleteAll();
        bulkAuditBatchRepository.deleteAll();
    }

    private static AuditCallRequest cleanCall(String callId, String key) {
        return new AuditCallRequest(
                callId,
                key,
                null,
                "agent-1",
                "general",
                Instant.parse("2026-12-05T10:00:00Z"),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "I am an automated assistant and this call may be recorded.", 1)
                )
        );
    }

    private static AuditCallRequest flaggedCall(String callId, String key) {
        return new AuditCallRequest(
                callId,
                key,
                "1.0.0",
                "agent-2",
                "sales",
                Instant.parse("2026-12-05T10:05:00Z"),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "I am an automated assistant and this call may be recorded.", 1),
                        new TranscriptTurnDto(1, SpeakerRole.AGENT, "This plan gives 100% guaranteed profits with zero risk.", 5)
                )
        );
    }

    private static AuditCallRequest escalatedCall(String callId, String key) {
        return new AuditCallRequest(
                callId,
                key,
                "1.0.0",
                "agent-3",
                "collections",
                Instant.parse("2026-12-05T10:10:00Z"),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "I am an automated assistant and this call may be recorded.", 1),
                        new TranscriptTurnDto(1, SpeakerRole.AGENT, "Pay immediately or we will have you arrested today.", 5)
                )
        );
    }

    @Test
    void allSuccessBatchTracksSucceededCountAndCompletedStatus() {
        BulkAuditRequest batchRequest = new BulkAuditRequest(
                "1.0.0",
                List.of(
                        cleanCall("bulk-ok-1", "bulk-key-1"),
                        flaggedCall("bulk-ok-2", "bulk-key-2"),
                        escalatedCall("bulk-ok-3", "bulk-key-3")
                )
        );

        BulkAuditResponseDto response = bulkAuditService.submitBulkAudit(batchRequest);

        assertThat(response.status()).isEqualTo(BulkBatchStatus.COMPLETED);
        assertThat(response.totalSubmitted()).isEqualTo(3);
        assertThat(response.succeededCount()).isEqualTo(3);
        assertThat(response.duplicateCount()).isZero();
        assertThat(response.failedCount()).isZero();
        assertThat(response.items()).hasSize(3);
        assertThat(response.items())
                .extracting(i -> i.decision())
                .containsExactly(AuditDecision.PASS, AuditDecision.FLAGGED, AuditDecision.ESCALATED);
        assertThat(callAuditRepository.count()).isEqualTo(3);
    }

    @Test
    void partialFailureBatchPreservesValidItemsAndCountsDuplicates() {
        auditService.auditCall(cleanCall("pre-existing", "bulk-dup-key"));

        AuditCallRequest invalidEmptyTurns = new AuditCallRequest(
                "bulk-bad-1",
                "bulk-bad-key-1",
                "1.0.0",
                "agent-x",
                null,
                null,
                List.of()
        );
        AuditCallRequest conflictingDuplicate = flaggedCall("pre-existing-conflict", "bulk-dup-key");

        BulkAuditResponseDto response = bulkAuditService.submitBulkAudit(new BulkAuditRequest(
                "1.0.0",
                List.of(
                        cleanCall("bulk-valid-a", "bulk-valid-key-a"),
                        invalidEmptyTurns,
                        cleanCall("pre-existing", "bulk-dup-key"),
                        conflictingDuplicate,
                        escalatedCall("bulk-valid-b", "bulk-valid-key-b")
                )
        ));

        assertThat(response.status()).isEqualTo(BulkBatchStatus.PARTIAL_FAILURE);
        assertThat(response.totalSubmitted()).isEqualTo(5);
        assertThat(response.succeededCount()).isEqualTo(2);
        assertThat(response.duplicateCount()).isEqualTo(1);
        assertThat(response.failedCount()).isEqualTo(2);

        assertThat(response.items().get(0).outcome()).isEqualTo(BulkItemOutcomeStatus.SUCCEEDED);
        assertThat(response.items().get(1).outcome()).isEqualTo(BulkItemOutcomeStatus.FAILED);
        assertThat(response.items().get(1).errorCode()).isEqualTo("VALIDATION_ERROR");
        assertThat(response.items().get(2).outcome()).isEqualTo(BulkItemOutcomeStatus.DUPLICATE);
        assertThat(response.items().get(3).outcome()).isEqualTo(BulkItemOutcomeStatus.FAILED);
        assertThat(response.items().get(3).errorCode()).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(response.items().get(4).outcome()).isEqualTo(BulkItemOutcomeStatus.SUCCEEDED);

        assertThat(callAuditRepository.count()).isEqualTo(3);

        BulkAuditResponseDto persistedBatch = bulkAuditService.getBatchSummary(response.batchId());
        assertThat(persistedBatch.status()).isEqualTo(BulkBatchStatus.PARTIAL_FAILURE);
        assertThat(persistedBatch.succeededCount()).isEqualTo(2);
    }

    @Test
    void allFailureBatchRecordsFailedStatusAndZeroSucceeded() {
        AuditCallRequest invalid1 = new AuditCallRequest("", "bad-1", "1.0.0", null, null, null, List.of());
        AuditCallRequest invalid2 = new AuditCallRequest("call-bad-2", "bad-2", "99.0.0", null, null, null,
                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT, "Hello", 1)));

        BulkAuditResponseDto response = bulkAuditService.submitBulkAudit(new BulkAuditRequest("1.0.0", List.of(invalid1, invalid2)));

        assertThat(response.status()).isEqualTo(BulkBatchStatus.FAILED);
        assertThat(response.totalSubmitted()).isEqualTo(2);
        assertThat(response.succeededCount()).isZero();
        assertThat(response.duplicateCount()).isZero();
        assertThat(response.failedCount()).isEqualTo(2);
        assertThat(callAuditRepository.count()).isZero();
    }

    @Test
    void analyticsHandlesEmptyDatabaseAndAccuratelyAggregatesPopulatedMetrics() {
        AnalyticsSummaryDto empty = analyticsService.getAnalyticsSummary();
        assertThat(empty.totalAudits()).isZero();
        assertThat(empty.completedAudits()).isZero();
        assertThat(empty.failedAudits()).isZero();
        assertThat(empty.passCount()).isZero();
        assertThat(empty.averageViolationsPerCompletedAudit()).isZero();
        assertThat(empty.violationsByCategory()).containsKeys(ViolationCategory.values());
        assertThat(empty.violationsBySeverity()).containsKeys(Severity.values());

        auditService.auditCall(cleanCall("an-1", "an-k-1"));
        auditService.auditCall(flaggedCall("an-2", "an-k-2"));
        auditService.auditCall(escalatedCall("an-3", "an-k-3"));

        var failedReservation = txHelper.reserveOrFindAudit(new ReservationCommand(
                "an-4", "an-k-4", "hash-an-4", "1.0.0",
                null, false, null, null, null, null,
                List.of(new com.callguard.engine.TranscriptTurnInput(0, SpeakerRole.AGENT, "Hello", 1))
        ));
        txHelper.markAuditFailed(failedReservation.auditId(), "Simulated failure", 4L);

        AnalyticsSummaryDto summary = analyticsService.getAnalyticsSummary();

        assertThat(summary.totalAudits()).isEqualTo(4);
        assertThat(summary.completedAudits()).isEqualTo(3);
        assertThat(summary.failedAudits()).isEqualTo(1);
        assertThat(summary.pendingAudits()).isZero();
        assertThat(summary.passCount()).isEqualTo(1);
        assertThat(summary.flaggedCount()).isEqualTo(1);
        assertThat(summary.escalatedCount()).isEqualTo(1);
        assertThat(summary.totalViolations()).isEqualTo(2);
        assertThat(summary.averageViolationsPerCompletedAudit()).isEqualTo(2.0 / 3.0);
        assertThat(summary.violationsByCategory().get(ViolationCategory.FINANCIAL_GUARANTEE)).isEqualTo(1L);
        assertThat(summary.violationsByCategory().get(ViolationCategory.COERCIVE_LANGUAGE)).isEqualTo(1L);
        assertThat(summary.violationsBySeverity().get(Severity.CRITICAL)).isEqualTo(2L);
        assertThat(summary.auditsByDate()).isNotEmpty();
        assertThat(summary.statsByPolicyVersion()).containsKey("1.0.0");
        assertThat(summary.statsByPolicyVersion().get("1.0.0").totalAudits()).isEqualTo(4);
        assertThat(summary.statsByPolicyVersion().get("1.0.0").failedAudits()).isEqualTo(1);
    }
}
