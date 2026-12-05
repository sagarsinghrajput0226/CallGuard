package com.callguard.service;

import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.engine.EvaluationResult;
import com.callguard.engine.PolicyViolation;
import com.callguard.engine.TranscriptTurnInput;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.AuditTranscriptTurn;
import com.callguard.entity.BulkAuditBatchRecord;
import com.callguard.entity.CallAuditRecord;
import com.callguard.entity.PolicyViolationRecord;
import com.callguard.exception.AuditNotFoundException;
import com.callguard.exception.IdempotencyConflictException;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Encapsulates isolated {@code REQUIRES_NEW} transaction boundaries so persistence
 * rollbacks (e.g. unique-constraint races or finalization errors) never poison caller sessions.
 */
@Component
public class AuditTransactionHelper {

    private static final int MAX_EXCERPT_LEN = 1000;
    private static final int MAX_REASON_LEN = 1950;

    private final CallAuditRepository callAuditRepository;
    private final BulkAuditBatchRepository bulkAuditBatchRepository;
    private final AuditMapper mapper;

    public AuditTransactionHelper(
            CallAuditRepository callAuditRepository,
            BulkAuditBatchRepository bulkAuditBatchRepository,
            AuditMapper mapper
    ) {
        this.callAuditRepository = callAuditRepository;
        this.bulkAuditBatchRepository = bulkAuditBatchRepository;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReservationState reserveOrFindAudit(ReservationCommand command) {
        Optional<CallAuditRecord> existing = callAuditRepository.findByIdempotencyKey(command.idempotencyKey());
        if (existing.isPresent()) {
            CallAuditRecord found = existing.get();
            return new ReservationState(found.getId(), found.getRequestHash(), found.getStatus(), false);
        }

        CallAuditRecord record = new CallAuditRecord(
                command.callId(),
                command.idempotencyKey(),
                command.requestHash(),
                command.policyVersion()
        );
        record.setParentAuditId(command.parentAuditId());
        record.setReEvaluation(command.reEvaluation());
        record.setBulkBatchId(command.bulkBatchId());
        record.setAgentId(command.agentId());
        record.setCampaignOrQueue(command.campaignOrQueue());
        record.setCallTimestamp(command.callTimestamp());

        for (TranscriptTurnInput turn : command.turns()) {
            record.addTurn(new AuditTranscriptTurn(
                    turn.turnIndex(),
                    turn.speakerRole(),
                    turn.text(),
                    turn.offsetSeconds()
            ));
        }

        CallAuditRecord saved = callAuditRepository.saveAndFlush(record);
        return new ReservationState(saved.getId(), saved.getRequestHash(), saved.getStatus(), true);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public ReservationState findExistingByIdempotencyKey(String idempotencyKey) {
        CallAuditRecord found = callAuditRepository.findByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new AuditNotFoundException("Audit not found for idempotencyKey=" + idempotencyKey));
        return new ReservationState(found.getId(), found.getRequestHash(), found.getStatus(), false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public AuditDetailDto loadAuditDetail(UUID auditId, boolean idempotentReplay) {
        CallAuditRecord record = callAuditRepository.findWithViolationsById(auditId)
                .orElseThrow(() -> new AuditNotFoundException("Audit not found: " + auditId));
        List<AuditTranscriptTurn> turns = callAuditRepository.findTurnsByAuditId(auditId);
        return mapper.toDetailDto(record, turns, idempotentReplay);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public ReEvaluationSource loadReEvaluationSource(UUID originalAuditId) {
        CallAuditRecord record = callAuditRepository.findById(originalAuditId)
                .orElseThrow(() -> new AuditNotFoundException("Original audit not found: " + originalAuditId));
        if (record.getStatus() != AuditStatus.COMPLETED) {
            throw new IllegalStateException("Only COMPLETED audits can be re-evaluated (current status: " + record.getStatus() + ")");
        }
        List<AuditTranscriptTurn> turns = callAuditRepository.findTurnsByAuditId(originalAuditId);
        if (turns.isEmpty()) {
            throw new IllegalStateException("Original audit has no stored transcript turns: " + originalAuditId);
        }
        return new ReEvaluationSource(
                record.getId(),
                record.getCallId(),
                record.getAgentId(),
                record.getCampaignOrQueue(),
                record.getCallTimestamp(),
                mapper.toTurnInputsFromEntities(turns)
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditDetailDto finalizeCompletedAudit(
            UUID auditId,
            EvaluationResult result,
            long totalDurationMs
    ) {
        return finalizeCompletedAudit(auditId, result, totalDurationMs, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditDetailDto finalizeCompletedAudit(
            UUID auditId,
            EvaluationResult result,
            long totalDurationMs,
            List<TranscriptTurnInput> knownTurns
    ) {
        CallAuditRecord record = callAuditRepository.findById(auditId)
                .orElseThrow(() -> new AuditNotFoundException("Audit not found for finalization: " + auditId));
        if (record.getStatus() == AuditStatus.COMPLETED) {
            CallAuditRecord loaded = callAuditRepository.findWithViolationsById(auditId).orElse(record);
            List<AuditTranscriptTurn> turns = callAuditRepository.findTurnsByAuditId(auditId);
            return mapper.toDetailDto(loaded, turns, true);
        }

        if (record.getViolationCount() > 0) {
            record.clearViolations();
        }
        for (PolicyViolation violation : result.violations()) {
            record.addViolation(new PolicyViolationRecord(
                    violation.policyId(),
                    violation.policyVersion(),
                    violation.category(),
                    violation.severity(),
                    violation.speakerRole(),
                    violation.turnIndex(),
                    truncate(violation.matchedEvidence(), MAX_EXCERPT_LEN),
                    truncate(violation.explanation(), 2000),
                    violation.requiresEscalation()
            ));
        }

        record.markCompleted(
                result.decision(),
                result.escalationRequired(),
                truncate(result.escalationReason(), 500),
                truncate(result.summary(), 2000),
                totalDurationMs
        );

        CallAuditRecord saved = callAuditRepository.saveAndFlush(record);
        if (knownTurns != null) {
            List<TranscriptTurnDto> turnDtos = knownTurns.stream()
                    .map(t -> new TranscriptTurnDto(t.turnIndex(), t.speakerRole(), t.text(), t.offsetSeconds()))
                    .toList();
            return mapper.toDetailDtoFromTurnDtos(saved, turnDtos, false);
        }
        List<AuditTranscriptTurn> turns = callAuditRepository.findTurnsByAuditId(auditId);
        return mapper.toDetailDto(saved, turns, false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markAuditFailed(UUID auditId, String failureReason, long totalDurationMs) {
        callAuditRepository.findById(auditId).ifPresent(record -> {
            if (record.getStatus() != AuditStatus.COMPLETED) {
                String safeReason = (failureReason == null || failureReason.isBlank())
                        ? "Unexpected audit failure"
                        : truncate(failureReason, MAX_REASON_LEN);
                record.markFailed(safeReason, totalDurationMs);
                callAuditRepository.saveAndFlush(record);
            }
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BulkAuditBatchRecord createBatch(String policyVersion, int totalSubmitted) {
        return bulkAuditBatchRepository.saveAndFlush(new BulkAuditBatchRecord(policyVersion, totalSubmitted));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BulkAuditBatchRecord completeBatch(UUID batchId, int succeeded, int duplicate, int failed) {
        BulkAuditBatchRecord batch = bulkAuditBatchRepository.findById(batchId)
                .orElseThrow(() -> new AuditNotFoundException("Bulk batch not found: " + batchId));
        batch.markCompleted(succeeded, duplicate, failed);
        return bulkAuditBatchRepository.saveAndFlush(batch);
    }

    public static void verifyRequestHashMatches(ReservationState state, String expectedRequestHash, String idempotencyKey) {
        if (!state.requestHash().equals(expectedRequestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency key '" + idempotencyKey + "' was already used with a different request payload."
            );
        }
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen - 3) + "...";
    }

    public record ReservationCommand(
            String callId,
            String idempotencyKey,
            String requestHash,
            String policyVersion,
            UUID parentAuditId,
            boolean reEvaluation,
            UUID bulkBatchId,
            String agentId,
            String campaignOrQueue,
            Instant callTimestamp,
            List<TranscriptTurnInput> turns
    ) {
    }

    public record ReservationState(
            UUID auditId,
            String requestHash,
            AuditStatus status,
            boolean newlyCreated
    ) {
    }

    public record ReEvaluationSource(
            UUID originalAuditId,
            String callId,
            String agentId,
            String campaignOrQueue,
            Instant callTimestamp,
            List<TranscriptTurnInput> turns
    ) {
    }
}
