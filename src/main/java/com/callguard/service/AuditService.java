package com.callguard.service;

import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.AuditSummaryDto;
import com.callguard.dto.ReEvaluateAuditRequest;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.UUID;

/**
 * Primary service boundary for auditing calls, re-evaluating historical calls, and querying audit records.
 */
public interface AuditService {

    AuditDetailDto auditCall(AuditCallRequest request);

    AuditDetailDto auditCall(AuditCallRequest request, UUID bulkBatchId);

    AuditDetailDto reEvaluate(UUID originalAuditId, ReEvaluateAuditRequest request);

    AuditDetailDto getAuditById(UUID auditId);

    Page<AuditSummaryDto> listAudits(AuditStatus status, AuditDecision decision, String callId, Pageable pageable);

    Page<AuditSummaryDto> listAudits(
            AuditStatus status,
            AuditDecision decision,
            String policyVersion,
            String callId,
            Instant from,
            Instant to,
            Pageable pageable
    );

    Page<AuditSummaryDto> getReEvaluations(UUID parentAuditId, Pageable pageable);
}
