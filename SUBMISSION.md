# Yubi Engineering Campus Challenge — Submission

- **Candidate Roll Number:** `[CANDIDATE_ROLL_NUMBER]`
- **Problem Track:** Problem 4 — AI Voice Agent Safety & Invariant Verification
- **Project Name:** CallGuard
- **GitHub Repository:** `[GITHUB_REPOSITORY_URL]`
- **Target Commit SHA:** `[TARGET_COMMIT_SHA]`

## 1. Problem Definition

Autonomous financial voice agents risk fabricated return guarantees, unmasked PII readbacks, omitted disclosures, coercive phrasing, and ignored human-escalation requests. Naive auditing pipelines can also mask evaluation failures as `PASS` or double-audit retries under concurrency. CallGuard enforces deterministic compliance rules, strict lifecycle invariants, and idempotent persistence over voice-agent transcripts.

## 2. Solution Approach with Use Case

Designed for regulated lending and wealth-advisory voice agents, CallGuard separates responsibilities cleanly: upstream telephony and Automatic Speech Recognition (ASR) handle raw audio, while CallGuard deterministically audits normalized turn events (`AGENT` and `CUSTOMER`). Versioned policies (`1.0.0`) enforce `FIN-001` (financial guarantees), `PRI-001` (SSNs, CVVs/PINs/OTPs, bank numbers, Luhn-valid card PANs), `DIS-001` (recording and automated/terms disclosures), `COE-001` (coercive threats), and `ESC-001` (unacknowledged escalation triggers).

## 3. User Interface Design

Reviewers and operators interact via three surfaces:
1. **One-Command Demo (`run-demo.ps1`)**: Builds `callguard:1.0.0`, manages the non-root container and persistent volume `callguard_demo_data`, runs seven smoke checks (`tests/smoke-test.ps1`), and prints analytics. `cleanup-demo.ps1` removes the container while preserving stored data unless `-RemoveVolume` is passed.
2. **REST & Swagger UI (`/swagger-ui.html`, `/v3/api-docs`)**: Exposes single-call, paginated filtered search, re-evaluation, bulk, and analytics endpoints with `ApiErrorResponse` codes.
3. **PII-Safe Outputs**: `PiiRedactor` masks sensitive numbers in all violation excerpts and explanations.

## 4. System Architecture & Technical Approach

Built on Java 21, Spring Boot 3.4.3, JPA/Hibernate 6.6.8, and H2 2.3.232 (`Hikari maxPool=20`):
- **Engine (`com.callguard.engine`)**: `DeterministicPolicyEvaluationEngine` runs cached case-insensitive regexes (`PatternMatchHelper`), enforces speaker isolation, checks turn-sequence escalation, masks excerpts via `PiiRedactor`, and resolves `PASS`/`FLAGGED`/`ESCALATED`.
- **Service (`com.callguard.service`)**: `CallAuditService` computes canonical SHA-256 request hashes and isolates `REQUIRES_NEW` transactions via `AuditTransactionHelper`. `CallBulkAuditService` isolates up to 500 batch items independently; `CallAnalyticsService` executes DB `GROUP BY` projections.

## 5. Invariants, Concurrency & Edge Conditions

`CallAuditRecord` enforces `@PrePersist`/`@PreUpdate` invariants: `PENDING`/`FAILED` records never carry a decision; `FAILED` records require a non-blank `failureReason`; `COMPLETED` requires a decision; `CRITICAL` violations never yield `PASS`; and `escalationRequired` forces `ESCALATED`. Concurrent retries use a 1,024-stripe `ReentrantLock` plus a unique `idempotency_key` DB constraint (`200` replay on hash match, `409` on mismatch). `POST /api/v1/audits/{auditId}/reevaluate` creates immutable child records (`parentAuditId`). Sixty-four JUnit tests verify these behaviors.

## 6. Empirical Benchmarks & Performance Metrics

Using `BenchmarkRunner` (`web-application-type: none`, isolated file H2, seed `20261205`, Windows 11, Java 21.0.9, 16 logical cores, 3944 MB heap), five measured runs per scenario after warm-up yielded:
- **A (1 worker, 300 req):** `316.48 req/s` median (CV `30.3%`), E2E p95 `5.054 ms`, eval p95 `0.291 ms`.
- **B (8 workers, 1000 req):** `2051.01 req/s` median (`23.1%`), E2E p95 `6.395 ms`.
- **C (32 workers, 1200 req):** `2666.91 req/s` median (`11.2%`), E2E p95 `34.712 ms`.
- **D (64 workers, 1200 req):** `2575.49 req/s` median (`11.2%`), E2E p95 `46.277 ms`.
- **E (Replay, 16 workers, 1000 req):** `5255.34 req/s` median (`28.5%`), E2E p95 `7.046 ms`.
- **F (Adversarial, 8 workers, 400 req):** `1272.51 req/s` median (`15.7%`), E2E p95 `10.383 ms`.

`100,000 calls/day` averages `~1.16 calls/s` (`10x = 1,000,000/day ≈ 11.57 calls/s`), which is not equivalent to peak burst load; in-process throughput exceeded `2,051 req/s` at 8 workers, excluding HTTP/JSON overhead and multi-million-row growth.

## 7. Trade-Off Analysis & Scalability Limits

Deterministic rules provide sub-2ms explainability without LLM latency, trading semantic recall: paraphrasing, severe ASR noise, and spoken digit words evade regex/Luhn checks. At `10x` multi-node scale, embedded single-writer H2 (`Max Hikari Wait=44` at 64 threads), two `REQUIRES_NEW` commits per audit, single-JVM lock striping, and full-table `GROUP BY` analytics become bottlenecks. Remediation requires PostgreSQL, distributed idempotency locking or single-statement upserts, queue-backed ingestion, and partitioned analytics rollups.

## 8. AI Assistance Audit Log

Built with the IDE Antigravity AI assistant plus Maven, JUnit, and Docker CLI verification. Observed AI flaws fixed:
1. **DI constructor ambiguity (`ConfigurablePolicyCatalog`)**: Adding a test constructor omitted `@Autowired` on `ConfigurablePolicyCatalog(PolicyProperties)`, breaking Spring startup; fixed with `@Autowired`.
2. **Multi-PII miss & excerpt leakage (`PiiExposureEvaluator`, `AbstractAgentTurnPatternEvaluator`)**: Stopped at the first PII match per turn and left embedded SSNs/cards unredacted in `FIN-001`/`COE-001`/`ESC-001` excerpts; fixed via `findAllNonExcludedMatches` and shared `PiiRedactor`.
3. **Repeat-run port race & suppressed logs (`run-demo.ps1`)**: `docker rm -f` left Docker Desktop's host port briefly bound, breaking repeat runs, while `Write-Error` under `$ErrorActionPreference="Stop"` aborted `catch` before logging; fixed with `docker stop -t 10`, port-release polling, and reordered diagnostics.
