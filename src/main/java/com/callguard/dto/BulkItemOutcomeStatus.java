package com.callguard.dto;

/**
 * Outcome classification for a single item inside a bulk audit submission.
 */
public enum BulkItemOutcomeStatus {
    SUCCEEDED,
    DUPLICATE,
    FAILED
}
