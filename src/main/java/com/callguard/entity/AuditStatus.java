package com.callguard.entity;

/**
 * Lifecycle state of an audit execution.
 * A FAILED audit can never be represented as a clean COMPLETED/PASS audit.
 */
public enum AuditStatus {
    PENDING,
    COMPLETED,
    FAILED
}
