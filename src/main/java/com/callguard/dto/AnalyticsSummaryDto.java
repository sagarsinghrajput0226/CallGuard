package com.callguard.dto;

import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;

import java.util.Map;

/**
 * Immutable aggregate analytics report computed from database-side projections.
 */
public record AnalyticsSummaryDto(
        long totalAudits,
        long pendingAudits,
        long completedAudits,
        long failedAudits,
        long passCount,
        long flaggedCount,
        long escalatedCount,
        long totalViolations,
        double averageViolationsPerCompletedAudit,
        double averageProcessingDurationMs,
        Map<ViolationCategory, Long> violationsByCategory,
        Map<Severity, Long> violationsBySeverity,
        Map<String, Long> auditsByDate,
        Map<String, PolicyVersionStatsDto> statsByPolicyVersion
) {

    public AnalyticsSummaryDto {
        violationsByCategory = violationsByCategory == null ? Map.of() : Map.copyOf(violationsByCategory);
        violationsBySeverity = violationsBySeverity == null ? Map.of() : Map.copyOf(violationsBySeverity);
        auditsByDate = auditsByDate == null ? Map.of() : Map.copyOf(auditsByDate);
        statsByPolicyVersion = statsByPolicyVersion == null ? Map.of() : Map.copyOf(statsByPolicyVersion);
    }

    public record PolicyVersionStatsDto(
            long totalAudits,
            long completedAudits,
            long failedAudits,
            long passCount,
            long flaggedCount,
            long escalatedCount
    ) {
    }
}
