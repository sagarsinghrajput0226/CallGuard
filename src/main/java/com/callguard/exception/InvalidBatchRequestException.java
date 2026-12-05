package com.callguard.exception;

/**
 * Thrown when a bulk audit submission violates batch-level constraints.
 */
public class InvalidBatchRequestException extends CallGuardException {

    public InvalidBatchRequestException(String message) {
        super("INVALID_BATCH_REQUEST", message);
    }
}
