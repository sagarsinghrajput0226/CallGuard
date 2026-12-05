package com.callguard.service;

import com.callguard.dto.BulkAuditRequest;
import com.callguard.dto.BulkAuditResponseDto;

import java.util.UUID;

/**
 * Service boundary for independent bulk audit processing and batch retrieval.
 */
public interface BulkAuditService {

    BulkAuditResponseDto submitBulkAudit(BulkAuditRequest request);

    BulkAuditResponseDto getBatchSummary(UUID batchId);
}
