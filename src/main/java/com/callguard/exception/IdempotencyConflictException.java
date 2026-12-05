package com.callguard.exception;

/**
 * Thrown when an idempotency key is reused with a different canonical request payload.
 */
public class IdempotencyConflictException extends CallGuardException {

    public IdempotencyConflictException(String message) {
        super("IDEMPOTENCY_CONFLICT", message);
    }
}
