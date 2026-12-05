package com.callguard.entity;

/**
 * Execution status for a bulk audit submission batch.
 * Bulk items succeed or fail independently so valid records are never silently lost.
 */
public enum BulkBatchStatus {
    PROCESSING,
    COMPLETED,
    PARTIAL_FAILURE,
    FAILED
}
