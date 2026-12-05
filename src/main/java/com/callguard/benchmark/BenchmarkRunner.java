package com.callguard.benchmark;

import com.callguard.benchmark.BenchmarkMetrics.AggregateStats;
import com.callguard.benchmark.BenchmarkMetrics.BenchmarkSuiteReport;
import com.callguard.benchmark.BenchmarkMetrics.CorrectnessCheck;
import com.callguard.benchmark.BenchmarkMetrics.EnvironmentInfo;
import com.callguard.benchmark.BenchmarkMetrics.LatencyStats;
import com.callguard.benchmark.BenchmarkMetrics.RuntimeDiagnostics;
import com.callguard.benchmark.BenchmarkMetrics.ScenarioRunResult;
import com.callguard.benchmark.BenchmarkMetrics.ScenarioSummary;
import com.callguard.dto.AuditCallRequest;
import com.callguard.dto.AuditDetailDto;
import com.callguard.engine.PolicyEvaluationEngine;
import com.callguard.entity.AuditDecision;
import com.callguard.entity.AuditStatus;
import com.callguard.policy.PolicyCatalog;
import com.callguard.repository.BulkAuditBatchRepository;
import com.callguard.repository.CallAuditRepository;
import com.callguard.repository.PolicyViolationRepository;
import com.callguard.service.AuditMapper;
import com.callguard.service.AuditService;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Repeatable Spring Boot benchmark runner enabled when {@code callguard.benchmark.enabled=true}.
 * Executes configurable independent measured runs per scenario after warm-up, captures
 * GC/thread-contention/Hikari diagnostics, verifies DB invariants on every run, and exports CSV/JSON/MD.
 */
@Component
@ConditionalOnProperty(name = "callguard.benchmark.enabled", havingValue = "true")
public class BenchmarkRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BenchmarkRunner.class);

    private static final String METHODOLOGY_NOTE =
            "Each scenario performs an unmeasured warm-up pass followed by N independent measured runs. "
                    + "Between runs, all audit tables are cleared (and Scenario E re-seeds its 20-key idempotency pool). "
                    + "Per-request latency quantiles (p50, p95, p99, max) are exact nearest-rank values per run. "
                    + "Cross-run tables report median, mean, sample standard deviation (N-1), min, max, and CV% across the N runs; "
                    + "confidence intervals are intentionally omitted because N=5 is too small for normal-theory CI reliability.";

    private final AuditService auditService;
    private final PolicyEvaluationEngine evaluationEngine;
    private final PolicyCatalog policyCatalog;
    private final AuditMapper auditMapper;
    private final CallAuditRepository callAuditRepository;
    private final PolicyViolationRepository policyViolationRepository;
    private final BulkAuditBatchRepository bulkAuditBatchRepository;
    private final SyntheticTranscriptGenerator generator;
    private final BenchmarkReportWriter reportWriter;
    private final DataSource dataSource;
    private final int hibernateBatchSize;
    private final int configuredRuns;
    private final String scenarioFilter;
    private final String outputDirectory;

    public BenchmarkRunner(
            AuditService auditService,
            PolicyEvaluationEngine evaluationEngine,
            PolicyCatalog policyCatalog,
            AuditMapper auditMapper,
            CallAuditRepository callAuditRepository,
            PolicyViolationRepository policyViolationRepository,
            BulkAuditBatchRepository bulkAuditBatchRepository,
            SyntheticTranscriptGenerator generator,
            BenchmarkReportWriter reportWriter,
            DataSource dataSource,
            @Value("${spring.jpa.properties.hibernate.jdbc.batch_size:50}") int hibernateBatchSize,
            @Value("${callguard.benchmark.runs:5}") int configuredRuns,
            @Value("${callguard.benchmark.scenario:ALL}") String scenarioFilter,
            @Value("${callguard.benchmark.output-dir:benchmarks}") String outputDirectory
    ) {
        this.auditService = auditService;
        this.evaluationEngine = evaluationEngine;
        this.policyCatalog = policyCatalog;
        this.auditMapper = auditMapper;
        this.callAuditRepository = callAuditRepository;
        this.policyViolationRepository = policyViolationRepository;
        this.bulkAuditBatchRepository = bulkAuditBatchRepository;
        this.generator = generator;
        this.reportWriter = reportWriter;
        this.dataSource = dataSource;
        this.hibernateBatchSize = hibernateBatchSize;
        this.configuredRuns = Math.max(1, configuredRuns);
        this.scenarioFilter = scenarioFilter == null ? "ALL" : scenarioFilter.trim().toUpperCase(Locale.ROOT);
        this.outputDirectory = outputDirectory;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        List<BenchmarkScenarioConfig> selected = selectScenarios(defaultScenarios(), scenarioFilter);
        runAllScenarios(selected, configuredRuns, Path.of(outputDirectory));
    }

    public BenchmarkSuiteReport runAllScenarios(
            List<BenchmarkScenarioConfig> scenarios,
            int runsPerScenario,
            Path outputDir
    ) throws Exception {
        int effectiveRuns = Math.max(1, runsPerScenario);
        EnvironmentInfo env = captureEnvironmentInfo();
        List<ScenarioSummary> summaries = new ArrayList<>(scenarios.size());

        for (int idx = 0; idx < scenarios.size(); idx++) {
            BenchmarkScenarioConfig config = scenarios.get(idx);
            runWarmup(config);

            List<ScenarioRunResult> runResults = new ArrayList<>(effectiveRuns);
            for (int runNumber = 1; runNumber <= effectiveRuns; runNumber++) {
                ScenarioRunResult runResult = executeSingleMeasuredRun(config, runNumber, (idx * 100L) + runNumber);
                runResults.add(runResult);
                log.info("Scenario {} run {}/{}: throughput={} req/s, e2e p50={} ms, p95={} ms, p99={} ms, gc={}ms, blocked={}ms, hikariWait={}, pass={}",
                        config.id(),
                        runNumber,
                        effectiveRuns,
                        String.format(Locale.ROOT, "%.2f", runResult.throughputReqPerSec()),
                        String.format(Locale.ROOT, "%.3f", runResult.endToEndLatencyMs().p50Ms()),
                        String.format(Locale.ROOT, "%.3f", runResult.endToEndLatencyMs().p95Ms()),
                        String.format(Locale.ROOT, "%.3f", runResult.endToEndLatencyMs().p99Ms()),
                        runResult.diagnostics().gcTimeMsDelta(),
                        runResult.diagnostics().workerBlockedTimeMs(),
                        runResult.diagnostics().maxHikariThreadsAwaiting(),
                        runResult.correctness().passed());
            }

            AggregateStats aggregate = AggregateStats.fromRuns(runResults);
            summaries.add(new ScenarioSummary(
                    config.id(),
                    config.name(),
                    config.description(),
                    config.concurrency(),
                    config.warmupRequests(),
                    config.measuredRequests(),
                    aggregate,
                    runResults
            ));
            log.info("Scenario {} AGGREGATE (N={}): median={} req/s, mean={} req/s, stddev={} req/s, median p95={} ms (min={}, max={}), allPassed={}",
                    config.id(),
                    effectiveRuns,
                    String.format(Locale.ROOT, "%.2f", aggregate.medianThroughputRps()),
                    String.format(Locale.ROOT, "%.2f", aggregate.meanThroughputRps()),
                    String.format(Locale.ROOT, "%.2f", aggregate.stdDevThroughputRps()),
                    String.format(Locale.ROOT, "%.3f", aggregate.medianP95LatencyMs()),
                    String.format(Locale.ROOT, "%.3f", aggregate.minP95LatencyMs()),
                    String.format(Locale.ROOT, "%.3f", aggregate.maxP95LatencyMs()),
                    aggregate.allRunsPassedCorrectness());
        }

        BenchmarkSuiteReport report = new BenchmarkSuiteReport(
                Instant.now().toString(),
                SyntheticTranscriptGenerator.DEFAULT_SEED,
                effectiveRuns,
                METHODOLOGY_NOTE,
                env,
                summaries
        );
        reportWriter.writeReports(report, outputDir);
        cleanDatabase();
        return report;
    }

    private void runWarmup(BenchmarkScenarioConfig config) {
        cleanDatabase();
        String warmTag = "warm-" + config.id();
        List<AuditCallRequest> warmupRequests = generator.generateWarmupRequests(config, warmTag);
        for (AuditCallRequest req : warmupRequests) {
            auditService.auditCall(req);
            evaluationEngine.evaluate(req.callId(), auditMapper.toTurnInputs(req.turns()), req.policyVersion());
        }
        cleanDatabase();
    }

    private ScenarioRunResult executeSingleMeasuredRun(
            BenchmarkScenarioConfig config,
            int runNumber,
            long seedOffset
    ) throws Exception {
        cleanDatabase();
        String runTag = "bench-" + config.id() + "-r" + runNumber;

        List<AuditCallRequest> measuredRequests = generator.generateRequests(config, runTag, seedOffset);
        if (config.isIdempotencyReplayScenario()) {
            for (int i = 0; i < config.idempotencyReplayDistinctKeys(); i++) {
                auditService.auditCall(measuredRequests.get(i));
            }
        }

        long[] evalOnlyNanos = new long[measuredRequests.size()];
        long expectedViolationsFromEngine = 0L;
        Map<AuditDecision, Long> expectedDecisions = new EnumMap<>(AuditDecision.class);
        for (AuditDecision d : AuditDecision.values()) {
            expectedDecisions.put(d, 0L);
        }
        for (int i = 0; i < measuredRequests.size(); i++) {
            AuditCallRequest req = measuredRequests.get(i);
            var turnInputs = auditMapper.toTurnInputs(req.turns());
            long t0 = System.nanoTime();
            var evalRes = evaluationEngine.evaluate(req.callId(), turnInputs, req.policyVersion());
            evalOnlyNanos[i] = System.nanoTime() - t0;
            if (!config.isIdempotencyReplayScenario() || i < config.idempotencyReplayDistinctKeys()) {
                expectedViolationsFromEngine += evalRes.violations().size();
                expectedDecisions.merge(evalRes.decision(), 1L, Long::sum);
            }
        }

        ThreadMXBean threadMx = ManagementFactory.getThreadMXBean();
        if (threadMx.isThreadContentionMonitoringSupported() && !threadMx.isThreadContentionMonitoringEnabled()) {
            threadMx.setThreadContentionMonitoringEnabled(true);
        }

        long gcCountBefore = totalGcCount();
        long gcTimeBefore = totalGcTimeMs();
        long heapBeforeMb = usedHeapMb();

        long[] e2eNanos = new long[measuredRequests.size()];
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        AtomicInteger replays = new AtomicInteger();
        AtomicLong workerBlockedCount = new AtomicLong();
        AtomicLong workerBlockedTimeMs = new AtomicLong();
        AtomicInteger maxHikariAwaiting = new AtomicInteger();
        AtomicBoolean samplingActive = new AtomicBoolean(true);

        Thread samplerThread = startHikariSampler(samplingActive, maxHikariAwaiting);

        long wallStartNanos = System.nanoTime();
        if (config.concurrency() <= 1) {
            long blockedBefore = threadMx.isThreadContentionMonitoringEnabled()
                    ? threadMx.getThreadInfo(Thread.currentThread().threadId()).getBlockedTime() : 0L;
            long countBefore = threadMx.isThreadContentionMonitoringEnabled()
                    ? threadMx.getThreadInfo(Thread.currentThread().threadId()).getBlockedCount() : 0L;
            for (int i = 0; i < measuredRequests.size(); i++) {
                long t0 = System.nanoTime();
                try {
                    AuditDetailDto dto = auditService.auditCall(measuredRequests.get(i));
                    e2eNanos[i] = System.nanoTime() - t0;
                    succeeded.incrementAndGet();
                    if (dto.idempotentReplay()) {
                        replays.incrementAndGet();
                    }
                } catch (RuntimeException ex) {
                    e2eNanos[i] = System.nanoTime() - t0;
                    failed.incrementAndGet();
                }
            }
            if (threadMx.isThreadContentionMonitoringEnabled()) {
                ThreadInfo info = threadMx.getThreadInfo(Thread.currentThread().threadId());
                workerBlockedTimeMs.addAndGet(Math.max(0L, info.getBlockedTime() - blockedBefore));
                workerBlockedCount.addAndGet(Math.max(0L, info.getBlockedCount() - countBefore));
            }
        } else {
            executeConcurrent(
                    config.concurrency(),
                    measuredRequests,
                    e2eNanos,
                    succeeded,
                    failed,
                    replays,
                    threadMx,
                    workerBlockedCount,
                    workerBlockedTimeMs
            );
        }
        long wallDurationNanos = System.nanoTime() - wallStartNanos;
        samplingActive.set(false);
        samplerThread.join(1000L);

        long heapAfterMb = usedHeapMb();
        long gcCountDelta = Math.max(0L, totalGcCount() - gcCountBefore);
        long gcTimeDelta = Math.max(0L, totalGcTimeMs() - gcTimeBefore);

        double totalDurationMs = wallDurationNanos / 1_000_000.0;
        double throughputRps = (measuredRequests.size() * 1_000_000_000.0) / Math.max(1L, wallDurationNanos);

        long expectedAudits = config.isIdempotencyReplayScenario()
                ? config.idempotencyReplayDistinctKeys()
                : succeeded.get();

        CorrectnessCheck correctness = verifyCorrectness(
                config,
                expectedAudits,
                expectedViolationsFromEngine,
                expectedDecisions,
                failed.get(),
                replays.get()
        );

        return new ScenarioRunResult(
                config.id(),
                runNumber,
                config.concurrency(),
                measuredRequests.size(),
                succeeded.get(),
                failed.get(),
                replays.get(),
                totalDurationMs,
                throughputRps,
                LatencyStats.fromNanos(e2eNanos),
                LatencyStats.fromNanos(evalOnlyNanos),
                heapBeforeMb,
                heapAfterMb,
                new RuntimeDiagnostics(
                        gcCountDelta,
                        gcTimeDelta,
                        workerBlockedCount.get(),
                        workerBlockedTimeMs.get(),
                        maxHikariAwaiting.get()
                ),
                correctness
        );
    }

    private void executeConcurrent(
            int workers,
            List<AuditCallRequest> requests,
            long[] e2eNanos,
            AtomicInteger succeeded,
            AtomicInteger failed,
            AtomicInteger replays,
            ThreadMXBean threadMx,
            AtomicLong workerBlockedCount,
            AtomicLong workerBlockedTimeMs
    ) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        AtomicInteger cursor = new AtomicInteger(0);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>(workers);

        for (int w = 0; w < workers; w++) {
            futures.add(pool.submit(() -> {
                long tid = Thread.currentThread().threadId();
                boolean trackContention = threadMx.isThreadContentionMonitoringEnabled();
                long blockCountStart = trackContention ? threadMx.getThreadInfo(tid).getBlockedCount() : 0L;
                long blockTimeStart = trackContention ? threadMx.getThreadInfo(tid).getBlockedTime() : 0L;

                startGate.await();
                while (true) {
                    int idx = cursor.getAndIncrement();
                    if (idx >= requests.size()) {
                        break;
                    }
                    long t0 = System.nanoTime();
                    try {
                        AuditDetailDto dto = auditService.auditCall(requests.get(idx));
                        e2eNanos[idx] = System.nanoTime() - t0;
                        succeeded.incrementAndGet();
                        if (dto.idempotentReplay()) {
                            replays.incrementAndGet();
                        }
                    } catch (RuntimeException ex) {
                        e2eNanos[idx] = System.nanoTime() - t0;
                        failed.incrementAndGet();
                    }
                }
                if (trackContention) {
                    ThreadInfo info = threadMx.getThreadInfo(tid);
                    workerBlockedCount.addAndGet(Math.max(0L, info.getBlockedCount() - blockCountStart));
                    workerBlockedTimeMs.addAndGet(Math.max(0L, info.getBlockedTime() - blockTimeStart));
                }
                return null;
            }));
        }

        startGate.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
    }

    private Thread startHikariSampler(AtomicBoolean active, AtomicInteger maxAwaiting) {
        Thread thread = new Thread(() -> {
            HikariPoolMXBean mxBean = (dataSource instanceof HikariDataSource hikari)
                    ? hikari.getHikariPoolMXBean()
                    : null;
            while (active.get()) {
                if (mxBean != null) {
                    int waiting = mxBean.getThreadsAwaitingConnection();
                    maxAwaiting.accumulateAndGet(waiting, Math::max);
                }
                try {
                    Thread.sleep(2L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "hikari-sampler");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private CorrectnessCheck verifyCorrectness(
            BenchmarkScenarioConfig config,
            long expectedAudits,
            long expectedViolations,
            Map<AuditDecision, Long> expectedDecisions,
            int failedRequestCount,
            int replayCount
    ) {
        long actualAudits = callAuditRepository.count();
        long actualViolations = policyViolationRepository.count();
        long pendingCount = 0L;
        long completedCount = 0L;
        long failedCount = 0L;
        for (var row : callAuditRepository.countGroupedByStatus()) {
            if (row.getKey() == AuditStatus.PENDING) {
                pendingCount = row.getTotal();
            } else if (row.getKey() == AuditStatus.COMPLETED) {
                completedCount = row.getTotal();
            } else if (row.getKey() == AuditStatus.FAILED) {
                failedCount = row.getTotal();
            }
        }

        Map<AuditDecision, Long> actualDecisions = new EnumMap<>(AuditDecision.class);
        for (AuditDecision d : AuditDecision.values()) {
            actualDecisions.put(d, 0L);
        }
        for (var row : callAuditRepository.countGroupedByDecision()) {
            actualDecisions.put(row.getKey(), row.getTotal());
        }

        boolean replayInvariantOk = !config.isIdempotencyReplayScenario()
                || replayCount == config.measuredRequests();
        boolean decisionDistributionOk = actualDecisions.equals(expectedDecisions);

        boolean passed = failedRequestCount == 0
                && pendingCount == 0
                && failedCount == 0
                && completedCount == actualAudits
                && actualAudits == expectedAudits
                && actualViolations == expectedViolations
                && replayInvariantOk
                && decisionDistributionOk;

        String notes = passed
                ? "All persisted counts, violation totals, decision distribution, replay semantics, and zero-PENDING invariants verified."
                : String.format(
                "Mismatch: failedReq=%d, pending=%d, failed=%d, audits=%d/%d, violations=%d/%d, replays=%d/%d, decisions=%s/%s",
                failedRequestCount, pendingCount, failedCount, actualAudits, expectedAudits,
                actualViolations, expectedViolations, replayCount, config.measuredRequests(),
                actualDecisions, expectedDecisions);

        return new CorrectnessCheck(
                expectedAudits,
                actualAudits,
                completedCount,
                pendingCount,
                failedCount,
                expectedViolations,
                actualViolations,
                actualDecisions,
                passed,
                notes
        );
    }

    private void cleanDatabase() {
        callAuditRepository.deleteAll();
        bulkAuditBatchRepository.deleteAll();
    }

    private static List<BenchmarkScenarioConfig> selectScenarios(
            List<BenchmarkScenarioConfig> all,
            String filter
    ) {
        if (filter == null || filter.isBlank() || "ALL".equals(filter)) {
            return all;
        }
        Set<String> requested = Set.of(filter.split(","));
        List<BenchmarkScenarioConfig> filtered = all.stream()
                .filter(s -> requested.contains(s.id().toUpperCase(Locale.ROOT)))
                .toList();
        if (filtered.isEmpty()) {
            throw new IllegalArgumentException("No benchmark scenario matched filter: " + filter);
        }
        return filtered;
    }

    private EnvironmentInfo captureEnvironmentInfo() {
        String dbProduct = "H2";
        String dbVersion = "unknown";
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            dbProduct = meta.getDatabaseProductName();
            dbVersion = meta.getDatabaseProductVersion();
        } catch (Exception ignored) {
        }
        int maxPool = (dataSource instanceof HikariDataSource hikari) ? hikari.getMaximumPoolSize() : -1;
        return new EnvironmentInfo(
                System.getProperty("java.version"),
                System.getProperty("java.vendor"),
                System.getProperty("os.name"),
                System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / (1024 * 1024),
                dbProduct,
                dbVersion,
                maxPool,
                hibernateBatchSize,
                policyCatalog.activeVersion()
        );
    }

    private static long totalGcCount() {
        long sum = 0L;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = gc.getCollectionCount();
            if (count > 0) {
                sum += count;
            }
        }
        return sum;
    }

    private static long totalGcTimeMs() {
        long sum = 0L;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            long time = gc.getCollectionTime();
            if (time > 0) {
                sum += time;
            }
        }
        return sum;
    }

    private static long usedHeapMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    public static List<BenchmarkScenarioConfig> defaultScenarios() {
        return List.of(
                new BenchmarkScenarioConfig(
                        "A", "Baseline",
                        "Single worker, short transcripts (2-4 turns), 300 requests",
                        1, 50, 300, 2, 4, 0.35, 0, false
                ),
                new BenchmarkScenarioConfig(
                        "B", "Typical Workload",
                        "8 concurrent workers, mixed lengths (4-14 turns), 1000 requests",
                        8, 100, 1000, 4, 14, 0.35, 0, false
                ),
                new BenchmarkScenarioConfig(
                        "C", "High Concurrency",
                        "32 concurrent workers, mixed workloads, unique keys, 1200 requests",
                        32, 150, 1200, 4, 14, 0.35, 0, false
                ),
                new BenchmarkScenarioConfig(
                        "D", "Stress Workload",
                        "64 concurrent workers, longer transcripts (16-30 turns), 60% violation density, 1200 requests",
                        64, 150, 1200, 16, 30, 0.60, 0, false
                ),
                new BenchmarkScenarioConfig(
                        "E", "Idempotency Replay",
                        "16 concurrent workers replaying 20 pre-seeded keys, 1000 requests",
                        16, 50, 1000, 4, 8, 0.50, 20, false
                ),
                new BenchmarkScenarioConfig(
                        "F", "Adversarial Workload",
                        "8 concurrent workers, long 40-60 turn transcripts with repeated candidates & lookalikes, 400 requests",
                        8, 50, 400, 40, 60, 0.65, 0, true
                )
        );
    }
}
