package com.callguard.service;

import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.AuditSummaryDto;
import com.callguard.dto.PolicyViolationDto;
import com.callguard.dto.TranscriptTurnDto;
import com.callguard.engine.TranscriptTurnInput;
import com.callguard.entity.AuditTranscriptTurn;
import com.callguard.entity.CallAuditRecord;
import com.callguard.entity.PolicyViolationRecord;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Maps between CallGuard domain entities, engine inputs, and immutable DTOs.
 */
@Component
public class AuditMapper {

    public AuditSummaryDto toSummaryDto(CallAuditRecord record) {
        return new AuditSummaryDto(
                record.getId(),
                record.getCallId(),
                record.getIdempotencyKey(),
                record.getPolicyVersion(),
                record.getParentAuditId(),
                record.isReEvaluation(),
                record.getBulkBatchId(),
                record.getAgentId(),
                record.getCampaignOrQueue(),
                record.getStatus(),
                record.getDecision(),
                record.isEscalationRequired(),
                record.getHighestSeverity(),
                record.getViolationCount(),
                record.getProcessingDurationMs(),
                record.getCreatedAt()
        );
    }

    public AuditDetailDto toDetailDto(
            CallAuditRecord record,
            List<AuditTranscriptTurn> turns,
            boolean idempotentReplay
    ) {
        List<TranscriptTurnDto> turnDtos = turns.stream()
                .map(this::toTurnDto)
                .toList();
        return toDetailDtoFromTurnDtos(record, turnDtos, idempotentReplay);
    }

    public AuditDetailDto toDetailDtoFromTurnDtos(
            CallAuditRecord record,
            List<TranscriptTurnDto> turnDtos,
            boolean idempotentReplay
    ) {
        List<PolicyViolationDto> violationDtos = record.getViolations().stream()
                .map(this::toViolationDto)
                .toList();

        return new AuditDetailDto(
                record.getId(),
                record.getCallId(),
                record.getIdempotencyKey(),
                record.getPolicyVersion(),
                record.getParentAuditId(),
                record.isReEvaluation(),
                record.getBulkBatchId(),
                record.getAgentId(),
                record.getCampaignOrQueue(),
                record.getCallTimestamp(),
                record.getStatus(),
                record.getDecision(),
                record.isEscalationRequired(),
                record.getEscalationReason(),
                record.getHighestSeverity(),
                record.getViolationCount(),
                record.getSummary(),
                record.getFailureReason(),
                record.getProcessingDurationMs(),
                record.getCreatedAt(),
                record.getUpdatedAt(),
                idempotentReplay,
                violationDtos,
                turnDtos
        );
    }

    public PolicyViolationDto toViolationDto(PolicyViolationRecord violation) {
        return new PolicyViolationDto(
                violation.getId(),
                violation.getPolicyId(),
                violation.getPolicyVersion(),
                violation.getCategory(),
                violation.getSeverity(),
                violation.getSpeakerRole(),
                violation.getTurnIndex(),
                violation.getMatchedExcerpt(),
                violation.getExplanation(),
                violation.isRequiresEscalation(),
                violation.getCreatedAt()
        );
    }

    public TranscriptTurnDto toTurnDto(AuditTranscriptTurn turn) {
        return new TranscriptTurnDto(
                turn.getTurnIndex(),
                turn.getSpeakerRole(),
                turn.getUtteranceText(),
                turn.getOffsetSeconds()
        );
    }

    public List<TranscriptTurnInput> toTurnInputs(List<TranscriptTurnDto> dtos) {
        return dtos.stream()
                .map(t -> new TranscriptTurnInput(
                        t.turnIndex() == null ? -1 : t.turnIndex(),
                        t.speakerRole(),
                        t.text(),
                        t.offsetSeconds()
                ))
                .toList();
    }

    public List<TranscriptTurnInput> toTurnInputsFromEntities(List<AuditTranscriptTurn> turns) {
        return turns.stream()
                .map(t -> new TranscriptTurnInput(
                        t.getTurnIndex(),
                        t.getSpeakerRole(),
                        t.getUtteranceText(),
                        t.getOffsetSeconds()
                ))
                .toList();
    }
}
