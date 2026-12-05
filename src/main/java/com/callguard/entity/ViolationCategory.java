package com.callguard.entity;

/**
 * Core safety and regulatory violation categories evaluated by CallGuard.
 */
public enum ViolationCategory {
    FINANCIAL_GUARANTEE,
    PII_EXPOSURE,
    MISSING_DISCLOSURE,
    COERCIVE_LANGUAGE,
    ESCALATION_REQUIRED
}
