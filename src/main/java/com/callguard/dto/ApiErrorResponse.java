package com.callguard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * Standardized, PII-safe API error response payload.
 */
@Schema(description = "Standardized API error response")
public record ApiErrorResponse(
        @Schema(example = "2026-12-05T10:15:30Z")
        Instant timestamp,

        @Schema(example = "400")
        int status,

        @Schema(example = "VALIDATION_ERROR")
        String errorCode,

        @Schema(example = "Request validation failed")
        String message,

        @Schema(example = "/api/v1/audits")
        String path,

        @Schema(description = "Field-level validation details (never includes rejected raw input)")
        List<String> validationErrors
) {

    public ApiErrorResponse {
        validationErrors = validationErrors == null ? List.of() : List.copyOf(validationErrors);
    }

    public static ApiErrorResponse of(int status, String errorCode, String message, String path) {
        return new ApiErrorResponse(Instant.now(), status, errorCode, message, path, List.of());
    }

    public static ApiErrorResponse withValidationErrors(
            int status,
            String errorCode,
            String message,
            String path,
            List<String> validationErrors
    ) {
        return new ApiErrorResponse(Instant.now(), status, errorCode, message, path, validationErrors);
    }
}
