package com.callguard.exception;

/**
 * Thrown when a requested audit or bulk batch record cannot be found.
 */
public class AuditNotFoundException extends CallGuardException {

    public AuditNotFoundException(String message) {
        super("AUDIT_NOT_FOUND", message);
    }
}
