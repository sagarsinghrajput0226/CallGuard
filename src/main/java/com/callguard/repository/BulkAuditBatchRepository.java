package com.callguard.repository;

import com.callguard.entity.BulkAuditBatchRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Persistence access for {@link BulkAuditBatchRecord}.
 */
public interface BulkAuditBatchRepository extends JpaRepository<BulkAuditBatchRecord, UUID> {
}
