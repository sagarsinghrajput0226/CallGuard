package com.callguard.exception;

/**
 * Base domain exception for CallGuard carrying a stable machine-readable error code.
 */
public abstract class CallGuardException extends RuntimeException {

    private final String errorCode;

    protected CallGuardException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    protected CallGuardException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
