package com.callguard.benchmark;

import com.callguard.benchmark.BenchmarkMetrics.AggregateStats;
import com.callguard.benchmark.BenchmarkMetrics.BenchmarkSuiteReport;
import com.callguard.benchmark.BenchmarkMetrics.EnvironmentInfo;
import com.callguard.benchmark.BenchmarkMetrics.ScenarioRunResult;
import com.callguard.benchmark.BenchmarkMetrics.ScenarioSummary;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Persists raw per-run CSV, aggregated CSV, raw JSON, and aggregated Markdown benchmark reports.
 */
@Component
public class BenchmarkReportWriter {

    private final ObjectMapper objectMapper;

    public BenchmarkReportWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
    }

    public void writeReports(BenchmarkSuiteReport report, Path outputDir) throws IOException {
        Files.createDirectories(outputDir);

        Path jsonPath = outputDir.resolve("benchmark-results.json");
        objectMapper.writeValue(jsonPath.toFile(), report);

        Path perRunCsvPath = outputDir.resolve("benchmark-runs.csv");
        Files.writeString(perRunCsvPath, buildPerRunCsv(report), StandardCharsets.UTF_8);

        Path aggregatedCsvPath = outputDir.resolve("benchmark-results.csv");
        Files.writeString(aggregatedCsvPath, buildAggregatedCsv(report), StandardCharsets.UTF_8);

        Path markdownPath = outputDir.resolve("PERFORMANCE_REPORT.md");
        Files.writeString(markdownPath, buildMarkdown(report), StandardCharsets.UTF_8);
    }

    private String buildPerRunCsv(BenchmarkSuiteReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("scenario_id,run_number,concurrency,total_requests,succeeded,failed,replays,")
                .append("duration_ms,throughput_rps,e2e_avg_ms,e2e_p50_ms,e2e_p95_ms,e2e_p99_ms,e2e_max_ms,")
                .append("eval_avg_ms,eval_p50_ms,eval_p95_ms,eval_p99_ms,eval_max_ms,")
                .append("heap_before_mb,heap_after_mb,gc_count_delta,gc_time_ms_delta,")
                .append("worker_blocked_count,worker_blocked_ms,max_hikari_awaiting,")
                .append("persisted_audits,persisted_violations,pending_audits,failed_audits,correctness_passed\n");

        for (ScenarioSummary summary : report.scenarios()) {
            for (ScenarioRunResult r : summary.runs()) {
                sb.append(String.format(
                        Locale.ROOT,
                        "%s,%d,%d,%d,%d,%d,%d,%.2f,%.2f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s%n",
                        r.scenarioId(),
                        r.runNumber(),
                        r.concurrency(),
                        r.totalRequests(),
                        r.succeededRequests(),
                        r.failedRequests(),
                        r.idempotentReplayCount(),
                        r.totalDurationMs(),
                        r.throughputReqPerSec(),
                        r.endToEndLatencyMs().avgMs(),
                        r.endToEndLatencyMs().p50Ms(),
                        r.endToEndLatencyMs().p95Ms(),
                        r.endToEndLatencyMs().p99Ms(),
                        r.endToEndLatencyMs().maxMs(),
                        r.evaluationOnlyLatencyMs().avgMs(),
                        r.evaluationOnlyLatencyMs().p50Ms(),
                        r.evaluationOnlyLatencyMs().p95Ms(),
                        r.evaluationOnlyLatencyMs().p99Ms(),
                        r.evaluationOnlyLatencyMs().maxMs(),
                        r.heapUsedBeforeMb(),
                        r.heapUsedAfterMb(),
                        r.diagnostics().gcCountDelta(),
                        r.diagnostics().gcTimeMsDelta(),
                        r.diagnostics().workerBlockedCount(),
                        r.diagnostics().workerBlockedTimeMs(),
                        r.diagnostics().maxHikariThreadsAwaiting(),
                        r.correctness().actualPersistedAudits(),
                        r.correctness().actualPersistedViolations(),
                        r.correctness().pendingAudits(),
                        r.correctness().failedAudits(),
                        r.correctness().passed()
                ));
            }
        }
        return sb.toString();
    }

    private String buildAggregatedCsv(BenchmarkSuiteReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("scenario_id,scenario_name,concurrency,warmup_requests,requests_per_run,runs,")
                .append("mean_rps,median_rps,stddev_rps,min_rps,max_rps,cv_percent,")
                .append("median_e2e_avg_ms,median_e2e_p50_ms,median_e2e_p95_ms,min_e2e_p95_ms,max_e2e_p95_ms,")
                .append("median_e2e_p99_ms,median_e2e_max_ms,median_eval_p95_ms,all_runs_passed\n");

        for (ScenarioSummary s : report.scenarios()) {
            AggregateStats a = s.aggregate();
            sb.append(String.format(
                    Locale.ROOT,
                    "%s,\"%s\",%d,%d,%d,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%s%n",
                    s.scenarioId(),
                    s.scenarioName().replace("\"", "'"),
                    s.concurrency(),
                    s.warmupRequests(),
                    s.requestsPerRun(),
                    a.runCount(),
                    a.meanThroughputRps(),
                    a.medianThroughputRps(),
                    a.stdDevThroughputRps(),
                    a.minThroughputRps(),
                    a.maxThroughputRps(),
                    a.throughputCvPercent(),
                    a.medianAvgLatencyMs(),
                    a.medianP50LatencyMs(),
                    a.medianP95LatencyMs(),
                    a.minP95LatencyMs(),
                    a.maxP95LatencyMs(),
                    a.medianP99LatencyMs(),
                    a.medianMaxLatencyMs(),
                    a.medianEvalP95Ms(),
                    a.allRunsPassedCorrectness()
            ));
        }
        return sb.toString();
    }

    private String buildMarkdown(BenchmarkSuiteReport report) {
        EnvironmentInfo env = report.environment();
        StringBuilder sb = new StringBuilder();
        sb.append("# CallGuard Statistical Performance Benchmark Report\n\n");
        sb.append("- **Generated At**: ").append(report.generatedAtIso()).append("\n");
        sb.append("- **Deterministic Seed**: `").append(report.randomSeed()).append("`\n");
        sb.append("- **Independent Runs per Scenario**: `").append(report.configuredRunsPerScenario()).append("`\n");
        sb.append("- **Java**: ").append(env.javaVersion()).append(" (").append(env.javaVendor()).append(")\n");
        sb.append("- **OS / CPU**: ").append(env.osName()).append(" (").append(env.osArch()).append("), ")
                .append(env.availableProcessors()).append(" logical cores, Max Heap ").append(env.maxHeapMb()).append(" MB\n");
        sb.append("- **Database**: ").append(env.databaseProduct()).append(" ").append(env.databaseVersion())
                .append(" (Hikari maxPool=").append(env.hikariMaxPoolSize())
                .append(", Hibernate batch_size=").append(env.hibernateBatchSize()).append(")\n");
        sb.append("- **Policy Version**: `").append(env.activePolicyVersion()).append("`\n\n");

        sb.append("## Statistical Methodology\n\n");
        sb.append(report.methodologyNote()).append("\n\n");

        sb.append("## Aggregated Scenario Results (Across ").append(report.configuredRunsPerScenario()).append(" Independent Runs)\n\n");
        sb.append("| Scenario | Workers | Req/Run | Median rps | Mean rps | StdDev rps | Min–Max rps | CV (%) | Median p50 (ms) | Median p95 (ms) | p95 Range (ms) | Median p99 (ms) | Eval p95 (ms) | Correctness |\n");
        sb.append("| --- | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | ---: | --- | ---: | ---: | :---: |\n");
        for (ScenarioSummary s : report.scenarios()) {
            AggregateStats a = s.aggregate();
            sb.append(String.format(
                    Locale.ROOT,
                    "| %s (%s) | %d | %d | %.2f | %.2f | %.2f | %.2f–%.2f | %.1f%% | %.3f | %.3f | %.3f–%.3f | %.3f | %.3f | %s |\n",
                    s.scenarioId(),
                    s.scenarioName(),
                    s.concurrency(),
                    s.requestsPerRun(),
                    a.medianThroughputRps(),
                    a.meanThroughputRps(),
                    a.stdDevThroughputRps(),
                    a.minThroughputRps(),
                    a.maxThroughputRps(),
                    a.throughputCvPercent(),
                    a.medianP50LatencyMs(),
                    a.medianP95LatencyMs(),
                    a.minP95LatencyMs(),
                    a.maxP95LatencyMs(),
                    a.medianP99LatencyMs(),
                    a.medianEvalP95Ms(),
                    a.allRunsPassedCorrectness() ? "PASS" : "FAIL"
            ));
        }

        sb.append("\n## Target Assessment (100k/day = 1.16 req/s; 10x = 1M/day = 11.57 req/s)\n\n");
        for (ScenarioSummary s : report.scenarios()) {
            AggregateStats a = s.aggregate();
            sb.append(String.format(
                    Locale.ROOT,
                    "- **Scenario %s**: median `%.2f req/s` (`%.1fx` of 100k/day avg; `%.1fx` of 10x daily avg), median E2E p95 `%.3f ms` (range `%.3f–%.3f ms`).%n",
                    s.scenarioId(),
                    a.medianThroughputRps(),
                    a.medianThroughputRps() / 1.1574,
                    a.medianThroughputRps() / 11.5741,
                    a.medianP95LatencyMs(),
                    a.minP95LatencyMs(),
                    a.maxP95LatencyMs()
            ));
        }

        sb.append("\n## Per-Run Measurements\n\n");
        sb.append("| Scenario | Run | Throughput (req/s) | E2E p50 (ms) | E2E p95 (ms) | E2E p99 (ms) | GC Count / ms | Blocked ms | Max Hikari Wait | Audits | Violations | Pass |\n");
        sb.append("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: |\n");
        for (ScenarioSummary s : report.scenarios()) {
            for (ScenarioRunResult r : s.runs()) {
                sb.append(String.format(
                        Locale.ROOT,
                        "| %s | %d | %.2f | %.3f | %.3f | %.3f | %d / %d | %d | %d | %d | %d | %s |\n",
                        r.scenarioId(),
                        r.runNumber(),
                        r.throughputReqPerSec(),
                        r.endToEndLatencyMs().p50Ms(),
                        r.endToEndLatencyMs().p95Ms(),
                        r.endToEndLatencyMs().p99Ms(),
                        r.diagnostics().gcCountDelta(),
                        r.diagnostics().gcTimeMsDelta(),
                        r.diagnostics().workerBlockedTimeMs(),
                        r.diagnostics().maxHikariThreadsAwaiting(),
                        r.correctness().actualPersistedAudits(),
                        r.correctness().actualPersistedViolations(),
                        r.correctness().passed() ? "PASS" : "FAIL"
                ));
            }
        }
        return sb.toString();
    }
}
