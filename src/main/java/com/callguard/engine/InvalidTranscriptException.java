package com.callguard.engine;

/**
 * Thrown when an incoming transcript is null, empty, or structurally malformed.
 */
public class InvalidTranscriptException extends IllegalArgumentException {

    public InvalidTranscriptException(String message) {
        super(message);
    }
}
