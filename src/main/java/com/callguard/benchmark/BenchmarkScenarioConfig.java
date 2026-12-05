package com.callguard.benchmark;

/**
 * Immutable configuration describing one repeatable benchmark workload scenario.
 */
public record BenchmarkScenarioConfig(
        String id,
        String name,
        String description,
        int concurrency,
        int warmupRequests,
        int measuredRequests,
        int minTurns,
        int maxTurns,
        double violationRatio,
        int idempotencyReplayDistinctKeys,
        boolean adversarialMode
) {

    public boolean isIdempotencyReplayScenario() {
        return idempotencyReplayDistinctKeys > 0;
    }
}
