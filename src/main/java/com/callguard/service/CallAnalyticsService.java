package com.callguard.service;

import com.callguard.dto.AnalyticsSummaryDto;
import com.callguard.dto.AnalyticsSummaryDto.PolicyVersionStatsDto;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;
import com.callguard.repository.CallAuditRepository;
import com.callguard.repository.CallAuditRepository.DailyAuditCountProjection;
import com.callguard.repository.CallAuditRepository.DecisionCountProjection;
import com.callguard.repository.CallAuditRepository.PolicyVersionBreakdownProjection;
import com.callguard.repository.CallAuditRepository.StatusCountProjection;
import com.callguard.repository.PolicyViolationRepository;
import com.callguard.repository.PolicyViolationRepository.CategoryCountProjection;
import com.callguard.repository.PolicyViolationRepository.SeverityCountProjection;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Computes aggregate audit and violation analytics strictly through database-side
 * projection queries without loading entity graphs into JVM memory.
 */
@Service
public class CallAnalyticsService implements AnalyticsService {

    private final CallAuditRepository callAuditRepository;
    private final PolicyViolationRepository policyViolationRepository;

    public CallAnalyticsService(
            CallAuditRepository callAuditRepository,
            PolicyViolationRepository policyViolationRepository
    ) {
        this.callAuditRepository = callAuditRepository;
        this.policyViolationRepository = policyViolationRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public AnalyticsSummaryDto getAnalyticsSummary() {
        long totalAudits = callAuditRepository.count();

        Map<AuditStatus, Long> statusCounts = new EnumMap<>(AuditStatus.class);
        for (AuditStatus status : AuditStatus.values()) {
            statusCounts.put(status, 0L);
        }
        for (StatusCountProjection row : callAuditRepository.countGroupedByStatus()) {
            statusCounts.put(row.getKey(), row.getTotal());
        }

        Map<AuditDecision, Long> decisionCounts = new EnumMap<>(AuditDecision.class);
        for (AuditDecision decision : AuditDecision.values()) {
            decisionCounts.put(decision, 0L);
        }
        for (DecisionCountProjection row : callAuditRepository.countGroupedByDecision()) {
            decisionCounts.put(row.getKey(), row.getTotal());
        }

        Map<ViolationCategory, Long> byCategory = new EnumMap<>(ViolationCategory.class);
        for (ViolationCategory category : ViolationCategory.values()) {
            byCategory.put(category, 0L);
        }
        long totalViolations = 0L;
        for (CategoryCountProjection row : policyViolationRepository.countGroupedByCategory()) {
            byCategory.put(row.getCategory(), row.getTotal());
            totalViolations += row.getTotal();
        }

        Map<Severity, Long> bySeverity = new EnumMap<>(Severity.class);
        for (Severity severity : Severity.values()) {
            bySeverity.put(severity, 0L);
        }
        for (SeverityCountProjection row : policyViolationRepository.countGroupedBySeverity()) {
            bySeverity.put(row.getSeverity(), row.getTotal());
        }

        Double avgViolationsRaw = callAuditRepository.findAverageViolationsPerCompletedAudit();
        double averageViolations = avgViolationsRaw == null ? 0.0 : avgViolationsRaw;

        Double avgDurationRaw = callAuditRepository.findAverageProcessingDurationMs();
        double averageDurationMs = avgDurationRaw == null ? 0.0 : avgDurationRaw;

        Map<String, Long> auditsByDate = new LinkedHashMap<>();
        for (DailyAuditCountProjection row : callAuditRepository.countGroupedByDate()) {
            auditsByDate.put(row.getPeriodDate(), row.getTotal());
        }

        Map<String, PolicyVersionStatsDto> statsByVersion = buildPolicyVersionStats();

        return new AnalyticsSummaryDto(
                totalAudits,
                statusCounts.get(AuditStatus.PENDING),
                statusCounts.get(AuditStatus.COMPLETED),
                statusCounts.get(AuditStatus.FAILED),
                decisionCounts.get(AuditDecision.PASS),
                decisionCounts.get(AuditDecision.FLAGGED),
                decisionCounts.get(AuditDecision.ESCALATED),
                totalViolations,
                averageViolations,
                averageDurationMs,
                byCategory,
                bySeverity,
                auditsByDate,
                statsByVersion
        );
    }

    private Map<String, PolicyVersionStatsDto> buildPolicyVersionStats() {
        Map<String, MutableVersionAccumulator> accumulators = new LinkedHashMap<>();
        for (PolicyVersionBreakdownProjection row : callAuditRepository.countPolicyVersionBreakdown()) {
            MutableVersionAccumulator acc = accumulators.computeIfAbsent(
                    row.getPolicyVersion(),
                    k -> new MutableVersionAccumulator()
            );
            long count = row.getTotal();
            acc.total += count;
            if (row.getStatus() == AuditStatus.COMPLETED) {
                acc.completed += count;
            } else if (row.getStatus() == AuditStatus.FAILED) {
                acc.failed += count;
            }
            if (row.getDecision() == AuditDecision.PASS) {
                acc.pass += count;
            } else if (row.getDecision() == AuditDecision.FLAGGED) {
                acc.flagged += count;
            } else if (row.getDecision() == AuditDecision.ESCALATED) {
                acc.escalated += count;
            }
        }

        Map<String, PolicyVersionStatsDto> result = new LinkedHashMap<>();
        accumulators.forEach((version, acc) -> result.put(version, new PolicyVersionStatsDto(
                acc.total,
                acc.completed,
                acc.failed,
                acc.pass,
                acc.flagged,
                acc.escalated
        )));
        return result;
    }

    private static final class MutableVersionAccumulator {
        long total;
        long completed;
        long failed;
        long pass;
        long flagged;
        long escalated;
    }
}
