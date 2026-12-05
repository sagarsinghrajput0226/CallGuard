package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.AuditSummaryDto;
import com.callguard.dto.ReEvaluateAuditRequest;
import com.callguard.engine.EvaluationResult;
import com.callguard.engine.InvalidTranscriptException;
import com.callguard.engine.NormalizedTranscript;
import com.callguard.engine.PolicyEvaluationEngine;
import com.callguard.engine.TranscriptTurnInput;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.AuditTranscriptTurn;
import com.callguard.entity.CallAuditRecord;
import com.callguard.exception.AuditEvaluationException;
import com.callguard.exception.AuditNotFoundException;
import com.callguard.policy.PolicyCatalog;
import com.callguard.repository.CallAuditRepository;
import com.callguard.service.AuditTransactionHelper.ReEvaluationSource;
import com.callguard.service.AuditTransactionHelper.ReservationCommand;
import com.callguard.service.AuditTransactionHelper.ReservationState;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Orchestrates deterministic call auditing, concurrency-safe idempotency,
 * failure isolation, and immutable-history policy re-evaluation.
 */
@Service
public class CallAuditService implements AuditService {

    private static final int LOCK_STRIPES = 1024;

    private final PolicyEvaluationEngine evaluationEngine;
    private final PolicyCatalog policyCatalog;
    private final CallAuditRepository callAuditRepository;
    private final AuditTransactionHelper txHelper;
    private final RequestHashCalculator hashCalculator;
    private final AuditMapper mapper;
    private final ReentrantLock[] idempotencyLocks;

    public CallAuditService(
            PolicyEvaluationEngine evaluationEngine,
            PolicyCatalog policyCatalog,
            CallAuditRepository callAuditRepository,
            AuditTransactionHelper txHelper,
            RequestHashCalculator hashCalculator,
            AuditMapper mapper
    ) {
        this.evaluationEngine = evaluationEngine;
        this.policyCatalog = policyCatalog;
        this.callAuditRepository = callAuditRepository;
        this.txHelper = txHelper;
        this.hashCalculator = hashCalculator;
        this.mapper = mapper;
        this.idempotencyLocks = new ReentrantLock[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            this.idempotencyLocks[i] = new ReentrantLock();
        }
    }

    @Override
    public AuditDetailDto auditCall(AuditCallRequest request) {
        return auditCall(request, null);
    }

    @Override
    public AuditDetailDto auditCall(AuditCallRequest request, UUID bulkBatchId) {
        if (request == null) {
            throw new InvalidTranscriptException("AuditCallRequest must not be null");
        }
        if (request.idempotencyKey() == null || request.idempotencyKey().isBlank()) {
            throw new InvalidTranscriptException("idempotencyKey must not be blank");
        }

        String idempotencyKey = request.idempotencyKey().trim();
        String resolvedVersion = resolvePolicyVersion(request.policyVersion());
        List<TranscriptTurnInput> turnInputs = mapper.toTurnInputs(request.turns());
        NormalizedTranscript normalized = NormalizedTranscript.from(request.callId(), turnInputs);
        policyCatalog.getPolicies(resolvedVersion);

        String requestHash = hashCalculator.hashAuditRequest(request, resolvedVersion);
        ReservationCommand command = new ReservationCommand(
                normalized.callId(),
                idempotencyKey,
                requestHash,
                resolvedVersion,
                null,
                false,
                bulkBatchId,
                trimToNull(request.agentId()),
                trimToNull(request.campaignOrQueue()),
                request.callTimestamp(),
                normalized.allTurns()
        );

        return executeIdempotentAudit(command, normalized.allTurns());
    }

    @Override
    public AuditDetailDto reEvaluate(UUID originalAuditId, ReEvaluateAuditRequest request) {
        Objects.requireNonNull(originalAuditId, "originalAuditId must not be null");
        if (request == null) {
            throw new IllegalArgumentException("ReEvaluateAuditRequest must not be null");
        }

        String targetVersion = resolvePolicyVersion(request.targetPolicyVersion());
        policyCatalog.getPolicies(targetVersion);

        ReEvaluationSource source = txHelper.loadReEvaluationSource(originalAuditId);
        String idempotencyKey = (request.idempotencyKey() == null || request.idempotencyKey().isBlank())
                ? "reeval:" + originalAuditId + ":" + targetVersion
                : request.idempotencyKey().trim();

        String requestHash = hashCalculator.hashReEvaluationRequest(originalAuditId, targetVersion, source.turns());
        ReservationCommand command = new ReservationCommand(
                source.callId(),
                idempotencyKey,
                requestHash,
                targetVersion,
                originalAuditId,
                true,
                null,
                source.agentId(),
                source.campaignOrQueue(),
                source.callTimestamp(),
                source.turns()
        );

        return executeIdempotentAudit(command, source.turns());
    }

    @Override
    @Transactional(readOnly = true)
    public AuditDetailDto getAuditById(UUID auditId) {
        CallAuditRecord record = callAuditRepository.findWithViolationsById(auditId)
                .orElseThrow(() -> new AuditNotFoundException("Audit not found: " + auditId));
        List<AuditTranscriptTurn> turns = callAuditRepository.findTurnsByAuditId(auditId);
        return mapper.toDetailDto(record, turns, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AuditSummaryDto> listAudits(
            AuditStatus status,
            AuditDecision decision,
            String callId,
            Pageable pageable
    ) {
        return listAudits(status, decision, null, callId, null, null, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AuditSummaryDto> listAudits(
            AuditStatus status,
            AuditDecision decision,
            String policyVersion,
            String callId,
            Instant from,
            Instant to,
            Pageable pageable
    ) {
        return callAuditRepository.searchAudits(
                        status,
                        decision,
                        trimToNull(policyVersion),
                        trimToNull(callId),
                        from,
                        to,
                        pageable
                )
                .map(mapper::toSummaryDto);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AuditSummaryDto> getReEvaluations(UUID parentAuditId, Pageable pageable) {
        if (!callAuditRepository.existsById(parentAuditId)) {
            throw new AuditNotFoundException("Parent audit not found: " + parentAuditId);
        }
        return callAuditRepository.findByParentAuditId(parentAuditId, pageable)
                .map(mapper::toSummaryDto);
    }

    private AuditDetailDto executeIdempotentAudit(ReservationCommand command, List<TranscriptTurnInput> turns) {
        ReentrantLock lock = lockFor(command.idempotencyKey());
        lock.lock();
        try {
            long startNanos = System.nanoTime();
            ReservationState state = reserveSafely(command);

            if (!state.newlyCreated()) {
                AuditTransactionHelper.verifyRequestHashMatches(state, command.requestHash(), command.idempotencyKey());
                if (state.status() == AuditStatus.COMPLETED) {
                    return txHelper.loadAuditDetail(state.auditId(), true);
                }
                // Existing FAILED or interrupted PENDING audit with identical payload is retried in-place
                // without creating a duplicate row and without ever returning FAILED as a clean pass.
            }

            try {
                EvaluationResult result = evaluationEngine.evaluate(command.callId(), turns, command.policyVersion());
                long totalDurationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                return txHelper.finalizeCompletedAudit(state.auditId(), result, totalDurationMs, turns);
            } catch (RuntimeException ex) {
                long totalDurationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                recordFailureSafely(state.auditId(), ex, totalDurationMs);
                throw new AuditEvaluationException(
                        "Audit evaluation/persistence failed for callId=" + command.callId() + ": " + ex.getMessage(),
                        ex
                );
            }
        } finally {
            lock.unlock();
        }
    }

    private ReservationState reserveSafely(ReservationCommand command) {
        try {
            return txHelper.reserveOrFindAudit(command);
        } catch (DataIntegrityViolationException raceEx) {
            return txHelper.findExistingByIdempotencyKey(command.idempotencyKey());
        }
    }

    private void recordFailureSafely(UUID auditId, RuntimeException originalEx, long durationMs) {
        try {
            String reason = originalEx.getClass().getSimpleName() + ": " + originalEx.getMessage();
            txHelper.markAuditFailed(auditId, reason, durationMs);
        } catch (RuntimeException failurePersistEx) {
            originalEx.addSuppressed(failurePersistEx);
        }
    }

    private ReentrantLock lockFor(String idempotencyKey) {
        int index = (idempotencyKey.hashCode() & Integer.MAX_VALUE) % LOCK_STRIPES;
        return idempotencyLocks[index];
    }

    private String resolvePolicyVersion(String requestedVersion) {
        return (requestedVersion == null || requestedVersion.isBlank())
                ? policyCatalog.activeVersion()
                : requestedVersion.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
