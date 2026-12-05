package com.callguard.repository;

import com.callguard.entity.PolicyViolationRecord;
import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/**
 * Persistence access and aggregate analytics queries for {@link PolicyViolationRecord}.
 */
public interface PolicyViolationRepository extends JpaRepository<PolicyViolationRecord, UUID> {

    @Query("select v.category as category, count(v) as total from PolicyViolationRecord v group by v.category")
    List<CategoryCountProjection> countGroupedByCategory();

    @Query("select v.severity as severity, count(v) as total from PolicyViolationRecord v group by v.severity")
    List<SeverityCountProjection> countGroupedBySeverity();

    interface CategoryCountProjection {
        ViolationCategory getCategory();

        long getTotal();
    }

    interface SeverityCountProjection {
        Severity getSeverity();

        long getTotal();
    }
}
