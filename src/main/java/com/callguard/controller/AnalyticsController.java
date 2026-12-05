package com.callguard.controller;

import com.callguard.dto.AnalyticsSummaryDto;
import com.callguard.service.AnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Thin REST controller exposing database-aggregated compliance analytics.
 */
@RestController
@RequestMapping("/api/v1/analytics")
@Tag(name = "Compliance Analytics", description = "Aggregate audit decision, lifecycle status, violation, and policy-version metrics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/summary")
    @Operation(
            summary = "Retrieve aggregate audit and violation analytics",
            description = "Computes aggregate counts, severity/category breakdowns, daily volume, and policy-version statistics via DB-side projections."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Analytics summary computed successfully",
            content = @Content(schema = @Schema(implementation = AnalyticsSummaryDto.class))
    )
    public ResponseEntity<AnalyticsSummaryDto> getSummary() {
        return ResponseEntity.ok(analyticsService.getAnalyticsSummary());
    }
}
