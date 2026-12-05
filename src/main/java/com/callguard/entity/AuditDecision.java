package com.callguard.entity;

/**
 * Compliance outcome assigned once an audit completes evaluation.
 * Critical violations must never produce PASS.
 */
public enum AuditDecision {
    PASS,
    FLAGGED,
    ESCALATED
}
