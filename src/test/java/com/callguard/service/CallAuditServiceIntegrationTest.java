package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.AuditSummaryDto;
import com.callguard.dto.ReEvaluateAuditRequest;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.CallAuditRecord;
import com.callguard.entity.Severity;
import com.callguard.entity.SpeakerRole;
import com.callguard.exception.AuditEvaluationException;
import com.callguard.exception.IdempotencyConflictException;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import com.callguard.service.AuditTransactionHelper.ReservationCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class CallAuditServiceIntegrationTest {

    @DynamicPropertySource
    static void registerSecondPolicyVersion(DynamicPropertyRegistry registry) {
        registry.add("callguard.policy.versions[2.0.0][0].policyId", () -> "FIN-001");
        registry.add("callguard.policy.versions[2.0.0][0].name", () -> "Strict Financial Guarantee v2");
        registry.add("callguard.policy.versions[2.0.0][0].category", () -> "FINANCIAL_GUARANTEE");
        registry.add("callguard.policy.versions[2.0.0][0].severity", () -> "CRITICAL");
        registry.add("callguard.policy.versions[2.0.0][0].enabled", () -> "true");
        registry.add("callguard.policy.versions[2.0.0][0].requiresEscalation", () -> "true");
        registry.add("callguard.policy.versions[2.0.0][0].description", () -> "v2 escalates all financial guarantees");
        registry.add("callguard.policy.versions[2.0.0][0].matchPatterns[0]", () -> "\\bguaranteed\\s+returns?\\b");
    }

    @Autowired
    private AuditService auditService;

    @Autowired
    private CallAuditRepository callAuditRepository;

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

    private static AuditCallRequest compliantRequest(String callId, String idempotencyKey) {
        return new AuditCallRequest(
                callId,
                idempotencyKey,
                "1.0.0",
                "agent-101",
                "wealth-support",
                Instant.parse("2026-12-05T09:00:00Z"),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "Hello, I am an automated voice assistant and this call may be recorded.", 1),
                        new TranscriptTurnDto(1, SpeakerRole.CUSTOMER, "What are the terms?", 5),
                        new TranscriptTurnDto(2, SpeakerRole.AGENT, "Returns are not guaranteed and all accounts are subject to eligibility terms.", 10)
                )
        );
    }

    @Test
    void sameIdempotencyKeyAndSamePayloadReplaysWithoutDuplicateRow() {
        AuditCallRequest request = compliantRequest("call-idem-1", "key-idem-1");

        AuditDetailDto first = auditService.auditCall(request);
        AuditDetailDto replay = auditService.auditCall(request);

        assertThat(first.idempotentReplay()).isFalse();
        assertThat(first.status()).isEqualTo(AuditStatus.COMPLETED);
        assertThat(first.decision()).isEqualTo(AuditDecision.PASS);

        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(callAuditRepository.count()).isEqualTo(1);
    }

    @Test
    void sameIdempotencyKeyWithDifferentPayloadThrowsConflictAndPreservesOriginal() {
        AuditCallRequest firstReq = compliantRequest("call-conflict-1", "key-conflict-1");
        AuditDetailDto first = auditService.auditCall(firstReq);

        AuditCallRequest alteredReq = new AuditCallRequest(
                "call-conflict-1",
                "key-conflict-1",
                "1.0.0",
                "agent-101",
                "wealth-support",
                Instant.parse("2026-12-05T09:00:00Z"),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "This call may be recorded. Guaranteed returns of 20%!", 1)
                )
        );

        assertThatThrownBy(() -> auditService.auditCall(alteredReq))
                .isInstanceOf(IdempotencyConflictException.class);

        assertThat(callAuditRepository.count()).isEqualTo(1);
        AuditDetailDto persisted = auditService.getAuditById(first.id());
        assertThat(persisted.decision()).isEqualTo(AuditDecision.PASS);
    }

    @Test
    void concurrentDuplicateSubmissionsNeverCreateMultipleAudits() throws Exception {
        int threads = 12;
        AuditCallRequest request = new AuditCallRequest(
                "call-concurrent-1",
                "key-concurrent-1",
                "1.0.0",
                "agent-77",
                "collections",
                Instant.now(),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "Automated voice assistant: this call may be recorded.", 1),
                        new TranscriptTurnDto(1, SpeakerRole.AGENT, "I guarantee you guaranteed returns today.", 5)
                )
        );

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Callable<AuditDetailDto>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                startGate.await();
                return auditService.auditCall(request);
            });
        }

        List<Future<AuditDetailDto>> futures = tasks.stream().map(pool::submit).toList();
        ready.await();
        startGate.countDown();

        List<AuditDetailDto> outcomes = new ArrayList<>();
        for (Future<AuditDetailDto> future : futures) {
            outcomes.add(future.get());
        }
        pool.shutdown();

        Set<UUID> distinctIds = outcomes.stream().map(AuditDetailDto::id).collect(Collectors.toSet());
        long freshCount = outcomes.stream().filter(o -> !o.idempotentReplay()).count();

        assertThat(distinctIds).hasSize(1);
        assertThat(freshCount).isEqualTo(1);
        assertThat(callAuditRepository.count()).isEqualTo(1);
    }

    @Test
    void previouslyFailedAuditRetriesInPlaceWithoutCreatingDuplicateRow() {
        AuditCallRequest request = compliantRequest("call-retry-1", "key-retry-1");
        String hash = hashCalculator.hashAuditRequest(request, "1.0.0");

        var reserved = txHelper.reserveOrFindAudit(new ReservationCommand(
                request.callId(),
                request.idempotencyKey(),
                hash,
                "1.0.0",
                null,
                false,
                null,
                request.agentId(),
                request.campaignOrQueue(),
                request.callTimestamp(),
                List.of(
                        new com.callguard.engine.TranscriptTurnInput(0, SpeakerRole.AGENT, "Hello, I am an automated voice assistant and this call may be recorded.", 1),
                        new com.callguard.engine.TranscriptTurnInput(1, SpeakerRole.CUSTOMER, "What are the terms?", 5),
                        new com.callguard.engine.TranscriptTurnInput(2, SpeakerRole.AGENT, "Returns are not guaranteed and all accounts are subject to eligibility terms.", 10)
                )
        ));
        txHelper.markAuditFailed(reserved.auditId(), "Transient evaluator timeout", 5L);

        CallAuditRecord failedSnapshot = callAuditRepository.findById(reserved.auditId()).orElseThrow();
        assertThat(failedSnapshot.getStatus()).isEqualTo(AuditStatus.FAILED);
        assertThat(failedSnapshot.getDecision()).isNull();

        AuditDetailDto recovered = auditService.auditCall(request);
        assertThat(recovered.id()).isEqualTo(reserved.auditId());
        assertThat(recovered.status()).isEqualTo(AuditStatus.COMPLETED);
        assertThat(recovered.decision()).isEqualTo(AuditDecision.PASS);
        assertThat(recovered.failureReason()).isNull();
        assertThat(callAuditRepository.count()).isEqualTo(1);
    }

    @Test
    void reEvaluationPreservesOriginalAuditAndLinksLineageUnderNewPolicyVersion() {
        AuditCallRequest originalReq = new AuditCallRequest(
                "call-reeval-1",
                "key-reeval-orig",
                "1.0.0",
                "agent-22",
                "advisory",
                Instant.parse("2026-12-05T08:00:00Z"),
                List.of(
                        new TranscriptTurnDto(0, SpeakerRole.AGENT, "I am an automated voice assistant. This call may be recorded.", 1),
                        new TranscriptTurnDto(1, SpeakerRole.AGENT, "This plan offers guaranteed returns for you.", 8)
                )
        );

        AuditDetailDto original = auditService.auditCall(originalReq);
        assertThat(original.policyVersion()).isEqualTo("1.0.0");
        assertThat(original.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(original.highestSeverity()).isEqualTo(Severity.CRITICAL);
        assertThat(original.violationCount()).isEqualTo(1);
        assertThat(original.reEvaluation()).isFalse();
        assertThat(original.parentAuditId()).isNull();

        AuditDetailDto reEvaluated = auditService.reEvaluate(
                original.id(),
                new ReEvaluateAuditRequest("2.0.0", null)
        );

        assertThat(reEvaluated.id()).isNotEqualTo(original.id());
        assertThat(reEvaluated.parentAuditId()).isEqualTo(original.id());
        assertThat(reEvaluated.reEvaluation()).isTrue();
        assertThat(reEvaluated.policyVersion()).isEqualTo("2.0.0");
        assertThat(reEvaluated.decision()).isEqualTo(AuditDecision.ESCALATED);
        assertThat(reEvaluated.escalationRequired()).isTrue();
        assertThat(reEvaluated.turns()).hasSize(2);
        assertThat(reEvaluated.violations()).hasSize(1);

        AuditDetailDto originalReloaded = auditService.getAuditById(original.id());
        assertThat(originalReloaded.policyVersion()).isEqualTo("1.0.0");
        assertThat(originalReloaded.decision()).isEqualTo(AuditDecision.FLAGGED);
        assertThat(originalReloaded.escalationRequired()).isFalse();
        assertThat(originalReloaded.violations()).hasSize(1);

        Page<AuditSummaryDto> children = auditService.getReEvaluations(original.id(), PageRequest.of(0, 10));
        assertThat(children.getTotalElements()).isEqualTo(1);
        assertThat(children.getContent().getFirst().id()).isEqualTo(reEvaluated.id());
    }

    @Test
    void invalidInputDoesNotPersistAuditRecord() {
        AuditCallRequest invalid = new AuditCallRequest(
                "call-invalid-1",
                "key-invalid-1",
                "1.0.0",
                "agent-1",
                null,
                null,
                List.of()
        );

        assertThatThrownBy(() -> auditService.auditCall(invalid))
                .isNotInstanceOf(AuditEvaluationException.class);
        assertThat(callAuditRepository.count()).isZero();
    }
}
