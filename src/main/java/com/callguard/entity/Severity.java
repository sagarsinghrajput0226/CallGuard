package com.callguard.entity;

/**
 * Severity classification assigned to detected policy violations.
 */
public enum Severity {
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    CRITICAL(4);

    private final int rank;

    Severity(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public boolean isAtLeast(Severity threshold) {
        return threshold != null && this.rank >= threshold.rank;
    }

    public static Severity max(Severity first, Severity second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.rank >= second.rank ? first : second;
    }
}
