package com.callguard.benchmark;

import com.callguard.entity.AuditDecision;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Immutable benchmark measurement records, per-run diagnostics, and cross-run statistical summaries.
 */
public final class BenchmarkMetrics {

    private BenchmarkMetrics() {
    }

    public record EnvironmentInfo(
            String javaVersion,
            String javaVendor,
            String osName,
            String osArch,
            int availableProcessors,
            long maxHeapMb,
            String databaseProduct,
            String databaseVersion,
            int hikariMaxPoolSize,
            int hibernateBatchSize,
            String activePolicyVersion
    ) {
    }

    public record LatencyStats(
            double avgMs,
            double p50Ms,
            double p95Ms,
            double p99Ms,
            double maxMs
    ) {

        public static LatencyStats fromNanos(long[] nanos) {
            if (nanos == null || nanos.length == 0) {
                return new LatencyStats(0.0, 0.0, 0.0, 0.0, 0.0);
            }
            long[] copy = Arrays.copyOf(nanos, nanos.length);
            Arrays.sort(copy);

            double sumMs = 0.0;
            for (long n : copy) {
                sumMs += n / 1_000_000.0;
            }
            double avg = sumMs / copy.length;
            double p50 = percentileMs(copy, 0.50);
            double p95 = percentileMs(copy, 0.95);
            double p99 = percentileMs(copy, 0.99);
            double max = copy[copy.length - 1] / 1_000_000.0;
            return new LatencyStats(avg, p50, p95, p99, max);
        }

        private static double percentileMs(long[] sorted, double quantile) {
            int idx = (int) Math.ceil(quantile * sorted.length) - 1;
            int clamped = Math.max(0, Math.min(idx, sorted.length - 1));
            return sorted[clamped] / 1_000_000.0;
        }
    }

    public record RuntimeDiagnostics(
            long gcCountDelta,
            long gcTimeMsDelta,
            long workerBlockedCount,
            long workerBlockedTimeMs,
            int maxHikariThreadsAwaiting
    ) {
    }

    public record CorrectnessCheck(
            long expectedPersistedAudits,
            long actualPersistedAudits,
            long completedAudits,
            long pendingAudits,
            long failedAudits,
            long expectedPersistedViolations,
            long actualPersistedViolations,
            Map<AuditDecision, Long> decisionDistribution,
            boolean passed,
            String notes
    ) {
    }

    public record ScenarioRunResult(
            String scenarioId,
            int runNumber,
            int concurrency,
            int totalRequests,
            int succeededRequests,
            int failedRequests,
            int idempotentReplayCount,
            double totalDurationMs,
            double throughputReqPerSec,
            LatencyStats endToEndLatencyMs,
            LatencyStats evaluationOnlyLatencyMs,
            long heapUsedBeforeMb,
            long heapUsedAfterMb,
            RuntimeDiagnostics diagnostics,
            CorrectnessCheck correctness
    ) {
    }

    public record AggregateStats(
            int runCount,
            double meanThroughputRps,
            double medianThroughputRps,
            double stdDevThroughputRps,
            double minThroughputRps,
            double maxThroughputRps,
            double throughputCvPercent,
            double medianAvgLatencyMs,
            double medianP50LatencyMs,
            double medianP95LatencyMs,
            double minP95LatencyMs,
            double maxP95LatencyMs,
            double medianP99LatencyMs,
            double medianMaxLatencyMs,
            double medianEvalP95Ms,
            boolean allRunsPassedCorrectness
    ) {

        public static AggregateStats fromRuns(List<ScenarioRunResult> runs) {
            if (runs == null || runs.isEmpty()) {
                return new AggregateStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
            }
            int n = runs.size();
            double[] rps = runs.stream().mapToDouble(ScenarioRunResult::throughputReqPerSec).sorted().toArray();
            double meanRps = Arrays.stream(rps).average().orElse(0.0);
            double medianRps = median(rps);
            double stdDevRps = sampleStdDev(rps, meanRps);
            double cv = meanRps > 0.0 ? (stdDevRps / meanRps) * 100.0 : 0.0;

            double[] avgs = runs.stream().mapToDouble(r -> r.endToEndLatencyMs().avgMs()).sorted().toArray();
            double[] p50s = runs.stream().mapToDouble(r -> r.endToEndLatencyMs().p50Ms()).sorted().toArray();
            double[] p95s = runs.stream().mapToDouble(r -> r.endToEndLatencyMs().p95Ms()).sorted().toArray();
            double[] p99s = runs.stream().mapToDouble(r -> r.endToEndLatencyMs().p99Ms()).sorted().toArray();
            double[] maxs = runs.stream().mapToDouble(r -> r.endToEndLatencyMs().maxMs()).sorted().toArray();
            double[] evalP95s = runs.stream().mapToDouble(r -> r.evaluationOnlyLatencyMs().p95Ms()).sorted().toArray();

            boolean allOk = runs.stream().allMatch(r -> r.correctness().passed());
            return new AggregateStats(
                    n,
                    meanRps,
                    medianRps,
                    stdDevRps,
                    rps[0],
                    rps[n - 1],
                    cv,
                    median(avgs),
                    median(p50s),
                    median(p95s),
                    p95s[0],
                    p95s[n - 1],
                    median(p99s),
                    median(maxs),
                    median(evalP95s),
                    allOk
            );
        }

        private static double median(double[] sorted) {
            int n = sorted.length;
            if (n % 2 == 1) {
                return sorted[n / 2];
            }
            return (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
        }

        private static double sampleStdDev(double[] values, double mean) {
            if (values.length <= 1) {
                return 0.0;
            }
            double sumSq = 0.0;
            for (double v : values) {
                double diff = v - mean;
                sumSq += diff * diff;
            }
            return Math.sqrt(sumSq / (values.length - 1));
        }
    }

    public record ScenarioSummary(
            String scenarioId,
            String scenarioName,
            String description,
            int concurrency,
            int warmupRequests,
            int requestsPerRun,
            AggregateStats aggregate,
            List<ScenarioRunResult> runs
    ) {
    }

    public record BenchmarkSuiteReport(
            String generatedAtIso,
            long randomSeed,
            int configuredRunsPerScenario,
            String methodologyNote,
            EnvironmentInfo environment,
            List<ScenarioSummary> scenarios
    ) {
    }
}
