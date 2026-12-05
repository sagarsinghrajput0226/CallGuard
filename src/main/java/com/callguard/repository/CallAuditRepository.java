package com.callguard.repository;

import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.AuditTranscriptTurn;
import com.callguard.entity.CallAuditRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence access for {@link CallAuditRecord}, designed to prevent N+1 queries on listings and detail views.
 */
public interface CallAuditRepository extends JpaRepository<CallAuditRecord, UUID> {

    Optional<CallAuditRecord> findByIdempotencyKey(String idempotencyKey);

    @EntityGraph(attributePaths = {"violations"})
    Optional<CallAuditRecord> findWithViolationsById(UUID id);

    @EntityGraph(attributePaths = {"violations"})
    Optional<CallAuditRecord> findWithViolationsByIdempotencyKey(String idempotencyKey);

    @Query("select t from AuditTranscriptTurn t where t.auditRecord.id = :auditId order by t.turnIndex asc")
    List<AuditTranscriptTurn> findTurnsByAuditId(@Param("auditId") UUID auditId);

    Page<CallAuditRecord> findByCallId(String callId, Pageable pageable);

    Page<CallAuditRecord> findByStatus(AuditStatus status, Pageable pageable);

    Page<CallAuditRecord> findByDecision(AuditDecision decision, Pageable pageable);

    Page<CallAuditRecord> findByParentAuditId(UUID parentAuditId, Pageable pageable);

    List<CallAuditRecord> findByBulkBatchIdOrderByCreatedAtAsc(UUID bulkBatchId);

    @Query("""
            select a from CallAuditRecord a
            where (:status is null or a.status = :status)
              and (:decision is null or a.decision = :decision)
              and (:policyVersion is null or a.policyVersion = :policyVersion)
              and (:callId is null or a.callId = :callId)
              and (:fromTime is null or a.createdAt >= :fromTime)
              and (:toTime is null or a.createdAt <= :toTime)
            """)
    Page<CallAuditRecord> searchAudits(
            @Param("status") AuditStatus status,
            @Param("decision") AuditDecision decision,
            @Param("policyVersion") String policyVersion,
            @Param("callId") String callId,
            @Param("fromTime") Instant fromTime,
            @Param("toTime") Instant toTime,
            Pageable pageable
    );

    @Query("select a.status as key, count(a) as total from CallAuditRecord a group by a.status")
    List<StatusCountProjection> countGroupedByStatus();

    @Query("select a.decision as key, count(a) as total from CallAuditRecord a where a.decision is not null group by a.decision")
    List<DecisionCountProjection> countGroupedByDecision();

    @Query("select a.policyVersion as key, count(a) as total from CallAuditRecord a group by a.policyVersion")
    List<StringCountProjection> countGroupedByPolicyVersion();

    @Query("select avg(a.processingDurationMs) from CallAuditRecord a where a.status = com.callguard.entity.AuditStatus.COMPLETED")
    Double findAverageProcessingDurationMs();

    @Query("select avg(cast(a.violationCount as double)) from CallAuditRecord a where a.status = com.callguard.entity.AuditStatus.COMPLETED")
    Double findAverageViolationsPerCompletedAudit();

    @Query("select function('FORMATDATETIME', a.createdAt, 'yyyy-MM-dd') as periodDate, count(a) as total " +
            "from CallAuditRecord a group by function('FORMATDATETIME', a.createdAt, 'yyyy-MM-dd') " +
            "order by function('FORMATDATETIME', a.createdAt, 'yyyy-MM-dd') asc")
    List<DailyAuditCountProjection> countGroupedByDate();

    @Query("select a.policyVersion as policyVersion, a.status as status, a.decision as decision, count(a) as total " +
            "from CallAuditRecord a group by a.policyVersion, a.status, a.decision")
    List<PolicyVersionBreakdownProjection> countPolicyVersionBreakdown();

    interface StatusCountProjection {
        AuditStatus getKey();

        long getTotal();
    }

    interface DecisionCountProjection {
        AuditDecision getKey();

        long getTotal();
    }

    interface StringCountProjection {
        String getKey();

        long getTotal();
    }

    interface DailyAuditCountProjection {
        String getPeriodDate();

        long getTotal();
    }

    interface PolicyVersionBreakdownProjection {
        String getPolicyVersion();

        AuditStatus getStatus();

        AuditDecision getDecision();

        long getTotal();
    }
}
