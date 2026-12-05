package com.callguard.exception;

/**
 * Thrown when audit evaluation or persistence fails; never masked as a clean audit.
 */
public class AuditEvaluationException extends CallGuardException {

    public AuditEvaluationException(String message, Throwable cause) {
        super("AUDIT_EVALUATION_FAILED", message, cause);
    }
}
