package com.callguard.service;

import com.callguard.dto.AnalyticsSummaryDto;

/**
 * Service boundary for database-aggregated audit compliance analytics.
 */
public interface AnalyticsService {

    AnalyticsSummaryDto getAnalyticsSummary();
}
