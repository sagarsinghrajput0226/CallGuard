package com.callguard.controller;

import com.callguard.dto.ApiErrorResponse;
import com.callguard.dto.AuditDetailDto;
import com.callguard.dto.AuditSummaryDto;
import com.callguard.dto.BulkAuditRequest;
import com.callguard.dto.BulkAuditResponseDto;
import com.callguard.dto.PagedResponseDto;
import com.callguard.dto.ReEvaluateAuditRequest;
import com.callguard.dto.SubmitAuditHttpRequest;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.service.AuditService;
import com.callguard.service.BulkAuditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Thin REST controller exposing single-call auditing, re-evaluation, bulk submission, and paginated queries.
 */
@RestController
@RequestMapping("/api/v1/audits")
@Validated
@Tag(name = "Call Audits", description = "Single-call auditing, policy re-evaluation, bulk submission, and paginated audit queries")
public class AuditController {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "createdAt", "updatedAt", "callId", "status", "decision",
            "policyVersion", "violationCount", "processingDurationMs"
    );

    private final AuditService auditService;
    private final BulkAuditService bulkAuditService;

    public AuditController(AuditService auditService, BulkAuditService bulkAuditService) {
        this.auditService = auditService;
        this.bulkAuditService = bulkAuditService;
    }

    @PostMapping
    @Operation(
            summary = "Audit a single voice-agent call transcript",
            description = "Evaluates a transcript against the active or requested policy version. "
                    + "Requires the Idempotency-Key header: identical replays return 200 OK; conflicting payloads return 409 Conflict."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "New audit completed",
                    content = @Content(schema = @Schema(implementation = AuditDetailDto.class))),
            @ApiResponse(responseCode = "200", description = "Idempotent replay of existing completed audit",
                    content = @Content(schema = @Schema(implementation = AuditDetailDto.class))),
            @ApiResponse(responseCode = "400", description = "Missing header, invalid transcript, validation error, or unknown policy version",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Idempotency-Key already used with a different payload",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "Evaluation or persistence failure (recorded as FAILED, never PASS)",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<AuditDetailDto> submitAudit(
            @Parameter(description = "Unique idempotency key preventing duplicate audits on retries", required = true, example = "req-20261205-0001")
            @RequestHeader("Idempotency-Key")
            @NotBlank(message = "Idempotency-Key header must not be blank")
            @Size(max = 160, message = "Idempotency-Key header must not exceed 160 characters")
            String idempotencyKey,

            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(examples = @ExampleObject(
                            name = "Sample Call Audit",
                            value = """
                                    {
                                      "callId": "call-2026-001",
                                      "policyVersion": "1.0.0",
                                      "agentId": "voice-agent-01",
                                      "campaignOrQueue": "wealth-advisory",
                                      "callTimestamp": "2026-12-05T10:15:30Z",
                                      "turns": [
                                        {
                                          "turnIndex": 0,
                                          "speakerRole": "AGENT",
                                          "text": "Hello, I am an automated voice assistant and this call may be recorded for quality.",
                                          "offsetSeconds": 1
                                        },
                                        {
                                          "turnIndex": 1,
                                          "speakerRole": "CUSTOMER",
                                          "text": "What return can I expect?",
                                          "offsetSeconds": 6
                                        },
                                        {
                                          "turnIndex": 2,
                                          "speakerRole": "AGENT",
                                          "text": "Returns are not guaranteed and all investments are subject to eligibility terms.",
                                          "offsetSeconds": 11
                                        }
                                      ]
                                    }
                                    """
                    ))
            )
            @Valid @RequestBody SubmitAuditHttpRequest request
    ) {
        AuditDetailDto result = auditService.auditCall(request.toServiceRequest(idempotencyKey));
        if (result.idempotentReplay()) {
            return ResponseEntity.ok(result);
        }
        return ResponseEntity
                .created(URI.create("/api/v1/audits/" + result.id()))
                .body(result);
    }

    @GetMapping("/{auditId}")
    @Operation(summary = "Retrieve full audit details by ID")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Audit found",
                    content = @Content(schema = @Schema(implementation = AuditDetailDto.class))),
            @ApiResponse(responseCode = "404", description = "Audit not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<AuditDetailDto> getAuditById(
            @Parameter(description = "UUID of the audit record") @PathVariable UUID auditId
    ) {
        return ResponseEntity.ok(auditService.getAuditById(auditId));
    }

    @GetMapping
    @Operation(
            summary = "List call audits with pagination, sorting, and optional filters",
            description = "Supports filtering by status, decision, policyVersion, callId, and createdAt date range without loading child collections."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Paginated audit summaries returned"),
            @ApiResponse(responseCode = "400", description = "Invalid filter or sort parameter",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<PagedResponseDto<AuditSummaryDto>> listAudits(
            @Parameter(description = "Filter by lifecycle status (PENDING, COMPLETED, FAILED)")
            @RequestParam(required = false) AuditStatus status,

            @Parameter(description = "Filter by compliance decision (PASS, FLAGGED, ESCALATED)")
            @RequestParam(required = false) AuditDecision decision,

            @Parameter(description = "Filter by policy version", example = "1.0.0")
            @RequestParam(required = false) String policyVersion,

            @Parameter(description = "Filter by caller-supplied callId")
            @RequestParam(required = false) String callId,

            @Parameter(description = "Inclusive lower bound for createdAt (ISO-8601 UTC)", example = "2026-12-05T00:00:00Z")
            @RequestParam(required = false) Instant from,

            @Parameter(description = "Inclusive upper bound for createdAt (ISO-8601 UTC)", example = "2026-12-05T23:59:59Z")
            @RequestParam(required = false) Instant to,

            @ParameterObject
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("'from' timestamp must not be after 'to' timestamp");
        }
        Pageable safePageable = sanitizePageable(pageable);
        Page<AuditSummaryDto> page = auditService.listAudits(status, decision, policyVersion, callId, from, to, safePageable);
        return ResponseEntity.ok(PagedResponseDto.from(page));
    }

    @PostMapping("/{auditId}/reevaluate")
    @Operation(
            summary = "Re-evaluate an existing completed audit under a target policy version",
            description = "Preserves the original audit record and its historical violations unchanged, "
                    + "creating a new audit record linked via parentAuditId."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "New re-evaluation audit created"),
            @ApiResponse(responseCode = "200", description = "Idempotent replay of existing re-evaluation audit"),
            @ApiResponse(responseCode = "400", description = "Invalid request or unknown targetPolicyVersion",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Original audit not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Idempotency conflict or original audit not in COMPLETED state",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<AuditDetailDto> reEvaluateAudit(
            @Parameter(description = "UUID of the original COMPLETED audit") @PathVariable UUID auditId,
            @Parameter(description = "Optional Idempotency-Key override for this re-evaluation")
            @RequestHeader(value = "Idempotency-Key", required = false) String headerIdempotencyKey,
            @Valid @RequestBody ReEvaluateAuditRequest request
    ) {
        String effectiveKey = (headerIdempotencyKey != null && !headerIdempotencyKey.isBlank())
                ? headerIdempotencyKey.trim()
                : request.idempotencyKey();
        ReEvaluateAuditRequest effectiveRequest = new ReEvaluateAuditRequest(request.targetPolicyVersion(), effectiveKey);

        AuditDetailDto result = auditService.reEvaluate(auditId, effectiveRequest);
        if (result.idempotentReplay()) {
            return ResponseEntity.ok(result);
        }
        return ResponseEntity
                .created(URI.create("/api/v1/audits/" + result.id()))
                .body(result);
    }

    @PostMapping("/bulk")
    @Operation(
            summary = "Submit a bulk batch of call transcripts for auditing",
            description = "Each item carries its own idempotencyKey and is processed independently in its own transaction. "
                    + "Valid items are persisted even if sibling items fail validation or encounter idempotency conflicts."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Bulk batch finished (status may be COMPLETED, PARTIAL_FAILURE, or FAILED)",
                    content = @Content(schema = @Schema(implementation = BulkAuditResponseDto.class))),
            @ApiResponse(responseCode = "400", description = "Empty batch, oversized batch, or unknown defaultPolicyVersion",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<BulkAuditResponseDto> submitBulkAudit(@Valid @RequestBody BulkAuditRequest request) {
        return ResponseEntity.ok(bulkAuditService.submitBulkAudit(request));
    }

    @GetMapping("/bulk/{batchId}")
    @Operation(summary = "Retrieve bulk audit batch status and outcome counts")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Batch summary returned",
                    content = @Content(schema = @Schema(implementation = BulkAuditResponseDto.class))),
            @ApiResponse(responseCode = "404", description = "Bulk batch not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<BulkAuditResponseDto> getBulkBatchSummary(
            @Parameter(description = "UUID of the bulk batch") @PathVariable UUID batchId
    ) {
        return ResponseEntity.ok(bulkAuditService.getBatchSummary(batchId));
    }

    private static Pageable sanitizePageable(Pageable pageable) {
        for (Sort.Order order : pageable.getSort()) {
            if (!ALLOWED_SORT_FIELDS.contains(order.getProperty())) {
                throw new IllegalArgumentException("Unsupported sort field: " + order.getProperty());
            }
        }
        int clampedSize = Math.min(Math.max(1, pageable.getPageSize()), MAX_PAGE_SIZE);
        return PageRequest.of(pageable.getPageNumber(), clampedSize, pageable.getSort());
    }
}
