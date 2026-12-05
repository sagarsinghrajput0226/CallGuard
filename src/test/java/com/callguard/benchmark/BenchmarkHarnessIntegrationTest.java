package com.callguard.benchmark;

import com.callguard.benchmark.BenchmarkMetrics.AggregateStats;
import com.callguard.benchmark.BenchmarkMetrics.BenchmarkSuiteReport;
import com.callguard.benchmark.BenchmarkMetrics.LatencyStats;
import com.callguard.dto.AuditCallRequest;
import com.callguard.engine.PolicyEvaluationEngine;
import com.callguard.policy.PolicyCatalog;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import com.callguard.repository.PolicyViolationRepository;
import com.callguard.service.AuditMapper;
import com.callguard.service.AuditService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@SpringBootTest
@ActiveProfiles("test")
class BenchmarkHarnessIntegrationTest {

    @Autowired
    private AuditService auditService;

    @Autowired
    private PolicyEvaluationEngine evaluationEngine;

    @Autowired
    private PolicyCatalog policyCatalog;

    @Autowired
    private AuditMapper auditMapper;

    @Autowired
    private CallAuditRepository callAuditRepository;

    @Autowired
    private PolicyViolationRepository policyViolationRepository;

    @Autowired
    private BulkAuditBatchRepository bulkAuditBatchRepository;

    @Autowired
    private SyntheticTranscriptGenerator generator;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DataSource dataSource;

    @Test
    void syntheticGeneratorIsDeterministicForSameSeed() {
        BenchmarkScenarioConfig config = new BenchmarkScenarioConfig(
                "T", "Determinism", "Test determinism", 1, 5, 25, 3, 7, 0.5, 0, false
        );
        List<AuditCallRequest> first = generator.generateRequests(config, "run-a", 1L);
        List<AuditCallRequest> second = generator.generateRequests(config, "run-a", 1L);

        assertThat(first).isEqualTo(second);
    }

    @Test
    void latencyPercentileCalculationComputesExactOrderedQuantiles() {
        long[] nanos = new long[100];
        for (int i = 0; i < 100; i++) {
            nanos[i] = (i + 1) * 1_000_000L;
        }
        LatencyStats stats = LatencyStats.fromNanos(nanos);
        assertThat(stats.p50Ms()).isEqualTo(50.0);
        assertThat(stats.p95Ms()).isEqualTo(95.0);
        assertThat(stats.p99Ms()).isEqualTo(99.0);
        assertThat(stats.maxMs()).isEqualTo(100.0);
        assertThat(stats.avgMs()).isEqualTo(50.5);
    }

    @Test
    void benchmarkRunnerExecutesRepeatedIndependentRunsAndExportsAllArtifacts(@TempDir Path tempDir) throws Exception {
        BenchmarkRunner runner = new BenchmarkRunner(
                auditService,
                evaluationEngine,
                policyCatalog,
                auditMapper,
                callAuditRepository,
                policyViolationRepository,
                bulkAuditBatchRepository,
                generator,
                new BenchmarkReportWriter(objectMapper),
                dataSource,
                50,
                2,
                "ALL",
                tempDir.toString()
        );

        List<BenchmarkScenarioConfig> smoke = List.of(
                new BenchmarkScenarioConfig("S1", "Smoke", "Fast smoke", 2, 3, 10, 2, 4, 0.5, 0, false),
                new BenchmarkScenarioConfig("S2", "SmokeReplay", "Fast replay", 4, 2, 10, 2, 4, 0.5, 3, false)
        );

        BenchmarkSuiteReport report = runner.runAllScenarios(smoke, 2, tempDir);

        assertThat(report.configuredRunsPerScenario()).isEqualTo(2);
        assertThat(report.scenarios()).hasSize(2);
        assertThat(report.scenarios()).allSatisfy(summary -> {
            assertThat(summary.runs()).hasSize(2);
            AggregateStats agg = summary.aggregate();
            assertThat(agg.runCount()).isEqualTo(2);
            assertThat(agg.allRunsPassedCorrectness()).isTrue();
            assertThat(agg.minThroughputRps()).isLessThanOrEqualTo(agg.medianThroughputRps());
            assertThat(agg.medianThroughputRps()).isLessThanOrEqualTo(agg.maxThroughputRps());
            assertThat(agg.stdDevThroughputRps()).isCloseTo(
                    Math.sqrt(
                            (Math.pow(summary.runs().get(0).throughputReqPerSec() - agg.meanThroughputRps(), 2)
                                    + Math.pow(summary.runs().get(1).throughputReqPerSec() - agg.meanThroughputRps(), 2))
                    ),
                    within(0.01)
            );
        });
        assertThat(tempDir.resolve("benchmark-results.json")).exists();
        assertThat(tempDir.resolve("benchmark-results.csv")).exists();
        assertThat(tempDir.resolve("benchmark-runs.csv")).exists();
        assertThat(tempDir.resolve("PERFORMANCE_REPORT.md")).exists();
        assertThat(callAuditRepository.count()).isZero();
    }
}
