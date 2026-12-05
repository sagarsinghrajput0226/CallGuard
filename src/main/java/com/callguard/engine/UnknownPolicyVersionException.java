package com.callguard.engine;

/**
 * Thrown when an audit or re-evaluation requests a policy version absent from the policy catalog.
 */
public class UnknownPolicyVersionException extends IllegalArgumentException {

    public UnknownPolicyVersionException(String message) {
        super(message);
    }
}
