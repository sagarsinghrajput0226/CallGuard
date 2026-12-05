package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.BulkAuditItemResultDto;
import com.callguard.dto.BulkAuditRequest;
import com.callguard.dto.BulkAuditResponseDto;
import com.callguard.dto.BulkItemOutcomeStatus;
import com.callguard.entity.BulkAuditBatchRecord;
import com.callguard.entity.CallAuditRecord;
import com.callguard.exception.AuditNotFoundException;
import com.callguard.exception.CallGuardException;
import com.callguard.exception.InvalidBatchRequestException;
import com.callguard.policy.PolicyCatalog;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Processes bulk audit submissions item-by-item in independent transactions so
 * valid items are never rolled back or silently lost when sibling items fail.
 */
@Service
public class CallBulkAuditService implements BulkAuditService {

    private final AuditService auditService;
    private final AuditTransactionHelper txHelper;
    private final BulkAuditBatchRepository batchRepository;
    private final CallAuditRepository callAuditRepository;
    private final PolicyCatalog policyCatalog;
    private final Validator validator;
    private final int maxBatchSize;

    public CallBulkAuditService(
            AuditService auditService,
            AuditTransactionHelper txHelper,
            BulkAuditBatchRepository batchRepository,
            CallAuditRepository callAuditRepository,
            PolicyCatalog policyCatalog,
            Validator validator,
            @Value("${callguard.audit.bulk.max-batch-size:500}") int maxBatchSize
    ) {
        this.auditService = auditService;
        this.txHelper = txHelper;
        this.batchRepository = batchRepository;
        this.callAuditRepository = callAuditRepository;
        this.policyCatalog = policyCatalog;
        this.validator = validator;
        this.maxBatchSize = maxBatchSize;
    }

    @Override
    public BulkAuditResponseDto submitBulkAudit(BulkAuditRequest request) {
        if (request == null || request.calls() == null || request.calls().isEmpty()) {
            throw new InvalidBatchRequestException("Bulk request must contain at least one call");
        }
        if (request.calls().size() > maxBatchSize) {
            throw new InvalidBatchRequestException(
                    "Bulk batch size " + request.calls().size() + " exceeds maximum allowed " + maxBatchSize
            );
        }

        String defaultVersion = (request.defaultPolicyVersion() == null || request.defaultPolicyVersion().isBlank())
                ? policyCatalog.activeVersion()
                : request.defaultPolicyVersion().trim();
        policyCatalog.getPolicies(defaultVersion);

        BulkAuditBatchRecord batch = txHelper.createBatch(defaultVersion, request.calls().size());

        List<BulkAuditItemResultDto> itemResults = new ArrayList<>(request.calls().size());
        int succeeded = 0;
        int duplicates = 0;
        int failed = 0;

        for (int index = 0; index < request.calls().size(); index++) {
            AuditCallRequest rawItem = request.calls().get(index);
            BulkAuditItemResultDto outcome = processSingleItem(index, rawItem, defaultVersion, batch.getId());
            itemResults.add(outcome);

            switch (outcome.outcome()) {
                case SUCCEEDED -> succeeded++;
                case DUPLICATE -> duplicates++;
                case FAILED -> failed++;
            }
        }

        BulkAuditBatchRecord completedBatch = txHelper.completeBatch(batch.getId(), succeeded, duplicates, failed);
        return new BulkAuditResponseDto(
                completedBatch.getId(),
                completedBatch.getStatus(),
                completedBatch.getPolicyVersion(),
                completedBatch.getTotalSubmitted(),
                completedBatch.getSucceededCount(),
                completedBatch.getDuplicateCount(),
                completedBatch.getFailedCount(),
                completedBatch.getCreatedAt(),
                completedBatch.getCompletedAt(),
                itemResults
        );
    }

    @Override
    @Transactional(readOnly = true)
    public BulkAuditResponseDto getBatchSummary(UUID batchId) {
        BulkAuditBatchRecord batch = batchRepository.findById(batchId)
                .orElseThrow(() -> new AuditNotFoundException("Bulk batch not found: " + batchId));
        List<CallAuditRecord> batchAudits = callAuditRepository.findByBulkBatchIdOrderByCreatedAtAsc(batchId);
        List<BulkAuditItemResultDto> persistedItems = new ArrayList<>(batchAudits.size());
        for (int i = 0; i < batchAudits.size(); i++) {
            CallAuditRecord record = batchAudits.get(i);
            persistedItems.add(new BulkAuditItemResultDto(
                    i,
                    record.getCallId(),
                    record.getIdempotencyKey(),
                    BulkItemOutcomeStatus.SUCCEEDED,
                    record.getId(),
                    record.getStatus(),
                    record.getDecision(),
                    record.getPolicyVersion(),
                    null,
                    null
            ));
        }
        return new BulkAuditResponseDto(
                batch.getId(),
                batch.getStatus(),
                batch.getPolicyVersion(),
                batch.getTotalSubmitted(),
                batch.getSucceededCount(),
                batch.getDuplicateCount(),
                batch.getFailedCount(),
                batch.getCreatedAt(),
                batch.getCompletedAt(),
                persistedItems
        );
    }

    private BulkAuditItemResultDto processSingleItem(
            int index,
            AuditCallRequest rawItem,
            String defaultVersion,
            UUID batchId
    ) {
        if (rawItem == null) {
            return new BulkAuditItemResultDto(
                    index, null, null, BulkItemOutcomeStatus.FAILED,
                    null, null, null, defaultVersion,
                    "INVALID_ITEM", "Bulk item must not be null"
            );
        }

        AuditCallRequest effectiveItem = applyDefaultVersionIfBlank(rawItem, defaultVersion);
        Set<ConstraintViolation<AuditCallRequest>> violations = validator.validate(effectiveItem);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .sorted()
                    .collect(Collectors.joining("; "));
            return new BulkAuditItemResultDto(
                    index,
                    effectiveItem.callId(),
                    effectiveItem.idempotencyKey(),
                    BulkItemOutcomeStatus.FAILED,
                    null,
                    null,
                    null,
                    effectiveItem.policyVersion(),
                    "VALIDATION_ERROR",
                    message
            );
        }

        try {
            AuditDetailDto result = auditService.auditCall(effectiveItem, batchId);
            BulkItemOutcomeStatus outcome = result.idempotentReplay()
                    ? BulkItemOutcomeStatus.DUPLICATE
                    : BulkItemOutcomeStatus.SUCCEEDED;
            return new BulkAuditItemResultDto(
                    index,
                    result.callId(),
                    result.idempotencyKey(),
                    outcome,
                    result.id(),
                    result.status(),
                    result.decision(),
                    result.policyVersion(),
                    null,
                    null
            );
        } catch (CallGuardException ex) {
            return failedOutcome(index, effectiveItem, ex.getErrorCode(), ex.getMessage());
        } catch (IllegalArgumentException ex) {
            return failedOutcome(index, effectiveItem, "INVALID_REQUEST", ex.getMessage());
        } catch (RuntimeException ex) {
            return failedOutcome(index, effectiveItem, "INTERNAL_ERROR", ex.getMessage());
        }
    }

    private static AuditCallRequest applyDefaultVersionIfBlank(AuditCallRequest item, String defaultVersion) {
        if (item.policyVersion() != null && !item.policyVersion().isBlank()) {
            return item;
        }
        return new AuditCallRequest(
                item.callId(),
                item.idempotencyKey(),
                defaultVersion,
                item.agentId(),
                item.campaignOrQueue(),
                item.callTimestamp(),
                item.turns()
        );
    }

    private static BulkAuditItemResultDto failedOutcome(
            int index,
            AuditCallRequest item,
            String errorCode,
            String errorMessage
    ) {
        return new BulkAuditItemResultDto(
                index,
                item.callId(),
                item.idempotencyKey(),
                BulkItemOutcomeStatus.FAILED,
                null,
                null,
                null,
                item.policyVersion(),
                errorCode,
                errorMessage
        );
    }
}
