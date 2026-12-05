package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.BulkAuditRequest;
import com.callguard.dto.BulkAuditResponseDto;
import com.callguard.dto.ReEvaluateAuditRequest;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.engine.EvaluationResult;
import com.callguard.engine.TranscriptTurnInput;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.BulkBatchStatus;
import com.callguard.entity.CallAuditRecord;
import com.callguard.entity.PolicyViolationRecord;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.entity.ViolationCategory;
import com.callguard.exception.IdempotencyConflictException;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import com.callguard.repository.PolicyViolationRepository;
import com.callguard.service.AuditTransactionHelper.ReservationCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ConcurrencyAndRetryResilienceIntegrationTest {

    @Autowired
    private AuditService auditService;

    @Autowired
    private BulkAuditService bulkAuditService;

    @Autowired
    private CallAuditRepository callAuditRepository;

    @Autowired
    private PolicyViolationRepository policyViolationRepository;

    @Autowired
    private BulkAuditBatchRepository bulkAuditBatchRepository;

    @Autowired
    private AuditTransactionHelper txHelper;

    @Autowired
    private RequestHashCalculator hashCalculator;

    @BeforeEach
    void cleanDb() {
        callAuditRepository.deleteAll();
        bulkAuditBatchRepository.deleteAll();
    }

    @Test
    void concurrentMixedValidAndConflictingRequestsUnderSameIdempotencyKeyNeverCorruptData() throws Exception {
        String sharedKey = "mixed-race-key";
        AuditCallRequest validRequest = new AuditCallRequest(
                "call-mix-valid",
                sharedKey,
                "1.0.0",
                "agent-mix",
                "wealth",
                Instant.parse("2026-12-05T11:00:00Z"),
                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                        "I am an automated voice assistant and this call may be recorded.", 1))
        );
        AuditCallRequest conflictingRequest = new AuditCallRequest(
                "call-mix-conflict",
                sharedKey,
                "1.0.0",
                "agent-mix",
                "wealth",
                Instant.parse("2026-12-05T11:00:00Z"),
                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                        "Guaranteed 20% return, completely risk-free!", 1))
        );

        int validThreads = 10;
        int conflictThreads = 6;
        int totalThreads = validThreads + conflictThreads;
        CyclicBarrier barrier = new CyclicBarrier(totalThreads);
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);

        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < validThreads; i++) {
            tasks.add(() -> {
                barrier.await();
                try {
                    return "OK:" + auditService.auditCall(validRequest).id();
                } catch (IdempotencyConflictException ex) {
                    return "CONFLICT";
                }
            });
        }
        for (int i = 0; i < conflictThreads; i++) {
            tasks.add(() -> {
                barrier.await();
                try {
                    return "OK:" + auditService.auditCall(conflictingRequest).id();
                } catch (IdempotencyConflictException ex) {
                    return "CONFLICT";
                }
            });
        }

        List<Future<String>> futures = tasks.stream().map(pool::submit).toList();
        List<String> results = new ArrayList<>();
        for (Future<String> future : futures) {
            results.add(future.get());
        }
        pool.shutdown();

        assertThat(callAuditRepository.count()).isEqualTo(1);
        CallAuditRecord persisted = callAuditRepository.findByIdempotencyKey(sharedKey).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(AuditStatus.COMPLETED);

        long okCount = results.stream().filter(r -> r.startsWith("OK:")).count();
        long conflictCount = results.stream().filter("CONFLICT"::equals).count();
        assertThat(okCount + conflictCount).isEqualTo(totalThreads);

        if ("call-mix-valid".equals(persisted.getCallId())) {
            assertThat(persisted.getViolationCount()).isZero();
            assertThat(okCount).isEqualTo(validThreads);
            assertThat(conflictCount).isEqualTo(conflictThreads);
        } else {
            assertThat(persisted.getCallId()).isEqualTo("call-mix-conflict");
            assertThat(persisted.getViolationCount()).isEqualTo(2);
            assertThat(okCount).isEqualTo(conflictThreads);
            assertThat(conflictCount).isEqualTo(validThreads);
        }

        Set<String> returnedIds = results.stream()
                .filter(r -> r.startsWith("OK:"))
                .collect(Collectors.toSet());
        assertThat(returnedIds).containsExactly("OK:" + persisted.getId());
    }

    @Test
    void retryingFailedAuditClearsAnyStaleViolationsBeforeFinalizing() {
        AuditCallRequest cleanReq = new AuditCallRequest(
                "call-stale-retry",
                "idem-stale-retry",
                "1.0.0",
                "agent-1",
                "support",
                Instant.parse("2026-12-05T11:30:00Z"),
                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                        "I am an automated voice assistant and this call may be recorded.", 1))
        );
        String hash = hashCalculator.hashAuditRequest(cleanReq, "1.0.0");

        var reserved = txHelper.reserveOrFindAudit(new ReservationCommand(
                cleanReq.callId(),
                cleanReq.idempotencyKey(),
                hash,
                "1.0.0",
                null,
                false,
                null,
                cleanReq.agentId(),
                cleanReq.campaignOrQueue(),
                cleanReq.callTimestamp(),
                List.of(new TranscriptTurnInput(0, SpeakerRole.AGENT,
                        "I am an automated voice assistant and this call may be recorded.", 1))
        ));

        // Simulate an interrupted record that accumulated a stale violation before failing
        CallAuditRecord dirtyRecord = callAuditRepository.findWithViolationsById(reserved.auditId()).orElseThrow();
        dirtyRecord.addViolation(new PolicyViolationRecord(
                "FIN-001", "1.0.0", ViolationCategory.FINANCIAL_GUARANTEE,
                Severity.CRITICAL, SpeakerRole.AGENT, 0, "stale", "Stale violation", false
        ));
        dirtyRecord.markFailed("Interrupted before final commit", 2L);
        callAuditRepository.saveAndFlush(dirtyRecord);

        AuditDetailDto retried = auditService.auditCall(cleanReq);

        assertThat(retried.id()).isEqualTo(reserved.auditId());
        assertThat(retried.status()).isEqualTo(AuditStatus.COMPLETED);
        assertThat(retried.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(retried.violations()).isEmpty();
        assertThat(retried.violationCount()).isZero();
        assertThat(policyViolationRepository.count()).isZero();
        assertThat(callAuditRepository.count()).isEqualTo(1);
    }

    @Test
    void reEvaluatingFailedAuditIsRejectedAndRepeatedReEvaluationIsIdempotent() {
        var reserved = txHelper.reserveOrFindAudit(new ReservationCommand(
                "call-fail-src",
                "idem-fail-src",
                "hash-fail-src",
                "1.0.0",
                null,
                false,
                null,
                null,
                null,
                null,
                List.of(new TranscriptTurnInput(0, SpeakerRole.AGENT, "Hello", 1))
        ));
        txHelper.markAuditFailed(reserved.auditId(), "Failed evaluation", 1L);

        assertThatThrownBy(() -> auditService.reEvaluate(reserved.auditId(), new ReEvaluateAuditRequest("1.0.0", null)))
                .isInstanceOf(IllegalStateException.class);

        AuditDetailDto completed = auditService.auditCall(new AuditCallRequest(
                "call-reeval-idem",
                "idem-reeval-src",
                "1.0.0",
                null,
                null,
                null,
                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                        "I am an automated assistant and this call may be recorded.", 1))
        ));

        AuditDetailDto firstReEval = auditService.reEvaluate(completed.id(), new ReEvaluateAuditRequest("1.0.0", null));
        AuditDetailDto secondReEval = auditService.reEvaluate(completed.id(), new ReEvaluateAuditRequest("1.0.0", null));

        assertThat(firstReEval.idempotentReplay()).isFalse();
        assertThat(secondReEval.idempotentReplay()).isTrue();
        assertThat(secondReEval.id()).isEqualTo(firstReEval.id());
        assertThat(callAuditRepository.count()).isEqualTo(3);
    }

    @Test
    void bulkSummaryRetrievesPersistedBatchItemsAndAccurateCounts() {
        BulkAuditResponseDto submitted = bulkAuditService.submitBulkAudit(new BulkAuditRequest(
                "1.0.0",
                List.of(
                        new AuditCallRequest("b-1", "bk-1", "1.0.0", null, null, null,
                                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                                        "Automated voice assistant: this call may be recorded.", 1))),
                        new AuditCallRequest("b-bad", "bk-bad", "1.0.0", null, null, null, List.of()),
                        new AuditCallRequest("b-2", "bk-2", "1.0.0", null, null, null,
                                List.of(new TranscriptTurnDto(0, SpeakerRole.AGENT,
                                        "Automated voice assistant: this call may be recorded. Guaranteed 10% profit.", 1)))
                )
        ));

        assertThat(submitted.status()).isEqualTo(BulkBatchStatus.PARTIAL_FAILURE);
        assertThat(submitted.succeededCount()).isEqualTo(2);
        assertThat(submitted.failedCount()).isEqualTo(1);

        BulkAuditResponseDto summary = bulkAuditService.getBatchSummary(submitted.batchId());
        assertThat(summary.status()).isEqualTo(BulkBatchStatus.PARTIAL_FAILURE);
        assertThat(summary.succeededCount()).isEqualTo(2);
        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.items()).hasSize(2);
        assertThat(summary.items())
                .extracting(item -> item.callId())
                .containsExactlyInAnyOrder("b-1", "b-2");
    }
}
