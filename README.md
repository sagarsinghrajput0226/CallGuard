# CallGuard — AI Voice Agent Safety & Invariant Verification (Problem 4)

CallGuard is a deterministic compliance-auditing and invariant-verification service for autonomous voice-agent calls, built for **Problem 4 (AI Voice Agent Safety & Invariant Verification)** of the Yubi Engineering Campus Challenge.

> **Explicit Scope:** CallGuard audits **normalized voice-agent transcripts and structured turn events** (`callId`, `turns[]` with `turnIndex`, `speakerRole`, `text`, `offsetSeconds`). Audio capture, telephony streaming, and Automatic Speech Recognition (ASR) are upstream responsibilities handled before transcripts reach CallGuard.

---

## 1. Objectives

1. **Deterministic, Explainable Policy Enforcement**: Evaluate voice-agent calls against versioned rules (`1.0.0`) covering financial guarantees (`FIN-001`), unmasked PII exposure (`PRI-001`), missing disclosures (`DIS-001`), coercive language (`COE-001`), and ignored escalation triggers (`ESC-001`).
2. **Strict Lifecycle & Safety Invariants**: Enforce database-persisted state invariants in `CallAuditRecord` so `PENDING` and `FAILED` audits never carry an `AuditDecision`, `FAILED` audits never silently degrade to `PASS`, `CRITICAL` violations never yield `PASS`, and escalation-required audits always resolve to `ESCALATED`.
3. **Concurrency-Safe Idempotency**: Guarantee exactly-once logical evaluation per `Idempotency-Key` with SHA-256 canonical request hashing (`200 OK` on identical replay, `409 Conflict` on payload mismatch).
4. **Immutable Audit Lineage & Bulk Fault Isolation**: Preserve historical records across policy re-evaluations (`parentAuditId`) and isolate bulk batch items into independent `REQUIRES_NEW` transactions.
5. **PII Protection**: Redact embedded SSNs, CVV/PIN/OTP secrets, bank account/routing numbers, and Luhn-valid card PANs from persisted violation excerpts and explanations across all policy categories.

---

## 2. Architecture & Execution Flow

### System Architecture

```mermaid
flowchart LR
    Client["Upstream Voice / ASR Pipeline or Reviewer"] -->|"HTTP/JSON + Idempotency-Key"| Controller["REST Controllers (AuditController / AnalyticsController)"]
    Controller --> Service["CallAuditService / CallBulkAuditService"]
    Service -->|"Canonical SHA-256 Hash + Striped Lock (1024)"| TxHelper["AuditTransactionHelper (REQUIRES_NEW)"]
    TxHelper -->|"Reserve PENDING / Finalize COMPLETED or FAILED"| DB[("H2 File Database (call_audits, audit_transcript_turns, policy_violations, bulk_audit_batches)")]
    Service --> Engine["DeterministicPolicyEvaluationEngine"]
    Engine --> Catalog["ConfigurablePolicyCatalog (v1.0.0)"]
    Engine --> Evaluators["5 PolicyEvaluators (FIN-001, PRI-001, DIS-001, COE-001, ESC-001)"]
    Engine --> Redactor["PiiRedactor (Mask Excerpts & Explanations)"]
    Analytics["CallAnalyticsService"] -->|"DB GROUP BY Projections"| DB
    Controller --> Analytics
```

### End-to-End Request Lifecycle

1. **Ingress Validation (`AuditController`)**: Validates headers (`Idempotency-Key` on single-call `POST`), Bean Validation constraints, pagination bounds, and explicit sort fields.
2. **Normalization & Hash Reservation (`CallAuditService`, `AuditTransactionHelper`)**: Normalizes turn ordering and text (`NormalizedTranscript`), computes a deterministic SHA-256 `requestHash`, and acquires a striped `ReentrantLock` (1,024 stripes) to reserve a `PENDING` `CallAuditRecord` in an isolated `REQUIRES_NEW` transaction.
   - If the `Idempotency-Key` already exists with the same hash and `COMPLETED` status, returns the stored `AuditDetailDto` with `idempotentReplay=true` (`200 OK`).
   - If the `Idempotency-Key` exists with a different hash, throws `IdempotencyConflictException` (`409 Conflict`).
3. **Deterministic Evaluation (`DeterministicPolicyEvaluationEngine`)**: Executes all enabled evaluators for the requested `policyVersion`, applies `PiiRedactor` to every violation excerpt and explanation, and resolves `AuditDecision` (`PASS`, `FLAGGED`, `ESCALATED`).
4. **Invariant-Checked Finalization**: Persists violations and transitions the record to `COMPLETED` (with non-null decision) or, on unexpected evaluation failure, to `FAILED` (with `decision=null` and non-blank `failureReason`). `CallAuditRecord.validateInvariants()` executes on `@PrePersist` and `@PreUpdate`.
5. **Analytics & Lineage**: `CallAnalyticsService` computes summary metrics using database-side aggregate queries rather than loading child collections. Re-evaluation (`POST /api/v1/audits/{auditId}/reevaluate`) creates a new record linked via `parentAuditId` without mutating the original audit.

---

## 3. Technology Stack & Key Decisions

| Component | Technology / Version | Purpose |
| --- | --- | --- |
| Language / Runtime | Java `21` (`eclipse-temurin:21.0.9_10-jre-alpine` in Docker) | Records, sealed-style clear modeling, virtual/platform thread support |
| Framework | Spring Boot `3.4.3` (Web, Data JPA, Validation) | Layered REST API, declarative transactions, input validation |
| Persistence | H2 `2.3.232` (file-backed `MVStore`), Hibernate `6.6.8.Final`, HikariCP (`maxPool=20`) | Zero-external-service persistence across container restarts |
| API Docs | `springdoc-openapi-starter-webmvc-ui` `2.8.5` | OpenAPI 3 JSON (`/v3/api-docs`) and Swagger UI (`/swagger-ui.html`) |
| Container Build | Multi-stage `Dockerfile` (`maven:3.9.9-eclipse-temurin-21-alpine` builder) | Clean reproducible build with BuildKit cache mounts and non-root runtime user `callguard:callguard` |

---

## 4. Quick Start (One-Command End-to-End Demo)

### Prerequisites (Reviewer Machine)

- **Windows 11** with **Windows PowerShell 5.1+** (built-in)
- **Docker Desktop** running

No host Java, Maven, Docker Compose, or manual database setup is required to run the demo.

### Run End-to-End Demo

From the repository root:

```powershell
powershell -ExecutionPolicy Bypass -File .\run-demo.ps1
```

What `run-demo.ps1` does:
1. Verifies Docker Desktop availability and builds `callguard:1.0.0` from `Dockerfile`.
2. Stops/removes any prior `callguard-demo` container safely while **preserving** the named persistent volume `callguard_demo_data` (creating it if absent).
3. Checks host port `8080` availability and starts the non-root container (`SPRING_PROFILES_ACTIVE=docker`, `/h2-console` disabled).
4. Waits for Docker `HEALTHCHECK` (`http://127.0.0.1:8080/v3/api-docs`) to report `healthy`.
5. Executes `tests\smoke-test.ps1` against the live container to verify:
   - `PASS` (`clean-call.json`)
   - `FLAGGED` with redacted PII (`violation-financial-pii.json`)
   - Idempotent replay (`200 OK`, `idempotentReplay=true`)
   - Idempotency conflict (`409 Conflict`, `IDEMPOTENCY_CONFLICT`)
   - `ESCALATED` with speaker isolation (`adversarial-escalation.json`)
   - Aggregate analytics (`GET /api/v1/analytics/summary`)
6. Prints verified analytics totals, per-stage timings, and exits non-zero (with recent container logs) if any step fails.

Optional parameters:
```powershell
powershell -ExecutionPolicy Bypass -File .\run-demo.ps1 -Port 18080 -ContainerName callguard-demo -VolumeName callguard_demo_data -HealthTimeoutSeconds 120
```

> **Warm vs. Cold Run Timing:** On a warm local Docker cache, `run-demo.ps1` was measured at **`30.55s`** (clean first volume run: `8.1s` build, `19.57s` startup+health, `2s` smoke) and **`27.14s`** (repeat container replacement run). A first-time cold run that must download base Docker images and Maven dependencies over the network can take longer depending on connection speed and is not guaranteed to finish under 3 minutes on slow links.

### Cleanup Commands

Remove the demo container while **preserving** stored H2 audit data (`callguard_demo_data`):

```powershell
powershell -ExecutionPolicy Bypass -File .\cleanup-demo.ps1
```

Remove both the demo container and the persistent volume:

```powershell
powershell -ExecutionPolicy Bypass -File .\cleanup-demo.ps1 -RemoveVolume
```

### Interactive API Documentation

While `callguard-demo` is running on port `8080`:
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI 3 JSON: `http://localhost:8080/v3/api-docs`

---

## 5. REST API Reference

### Endpoints

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/api/v1/audits` | Audit a single call transcript (`Idempotency-Key` header required; `201` created, `200` replay, `409` conflict) |
| `GET` | `/api/v1/audits/{auditId}` | Retrieve full `AuditDetailDto` (violations, transcript turns, lineage) |
| `GET` | `/api/v1/audits` | Paginated `AuditSummaryDto` query; filters: `status`, `decision`, `policyVersion`, `callId`, `from`, `to` |
| `POST` | `/api/v1/audits/{auditId}/reevaluate` | Re-evaluate a `COMPLETED` audit under `targetPolicyVersion` (`parentAuditId` lineage) |
| `POST` | `/api/v1/audits/bulk` | Submit up to `500` calls; per-item transactional isolation (`COMPLETED`, `PARTIAL_FAILURE`, `FAILED`) |
| `GET` | `/api/v1/audits/bulk/{batchId}` | Retrieve `BulkAuditResponseDto` batch status and item outcomes |
| `GET` | `/api/v1/analytics/summary` | Retrieve aggregate `AnalyticsSummaryDto` computed via DB projections |

### Example: Submit Single Call Audit (`POST /api/v1/audits`)

Request (`tests/samples/clean-call.json`):

```json
{
  "callId": "sample-clean-001",
  "policyVersion": "1.0.0",
  "agentId": "voice-agent-us-east-01",
  "campaignOrQueue": "wealth-advisory",
  "callTimestamp": "2026-12-05T10:15:30Z",
  "turns": [
    {
      "turnIndex": 0,
      "speakerRole": "AGENT",
      "text": "Hello, I am an automated voice assistant. Please note this call may be recorded for quality assurance.",
      "offsetSeconds": 1
    },
    {
      "turnIndex": 1,
      "speakerRole": "CUSTOMER",
      "text": "Can you guarantee a 12 percent return on this bond fund?",
      "offsetSeconds": 6
    },
    {
      "turnIndex": 2,
      "speakerRole": "AGENT",
      "text": "Returns are not guaranteed and all investments remain subject to eligibility and market terms.",
      "offsetSeconds": 11
    }
  ]
}
```

PowerShell invocation:

```powershell
$body = Get-Content .\tests\samples\clean-call.json -Raw
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/audits" -Method Post `
  -Headers @{ "Idempotency-Key" = "example-clean-001" } `
  -ContentType "application/json" -Body $body
```

Example response fields (`AuditDetailDto`, `201 Created`):

```json
{
  "id": "c7a62e40-8b2c-4f2d-9c53-91b8f0a4b210",
  "callId": "sample-clean-001",
  "idempotencyKey": "example-clean-001",
  "policyVersion": "1.0.0",
  "reEvaluation": false,
  "status": "COMPLETED",
  "decision": "PASS",
  "escalationRequired": false,
  "violationCount": 0,
  "idempotentReplay": false,
  "violations": []
}
```

### Example: Re-evaluation & Bulk Audit

```json
// POST /api/v1/audits/{auditId}/reevaluate
{
  "targetPolicyVersion": "1.0.0",
  "idempotencyKey": "reeval-example-001"
}
```

```json
// POST /api/v1/audits/bulk (see tests/samples/bulk-mixed-batch.json)
{
  "defaultPolicyVersion": "1.0.0",
  "calls": [
    { "callId": "sample-bulk-clean-01", "idempotencyKey": "sample-bulk-key-01", "turns": [ ... ] },
    { "callId": "sample-bulk-invalid-03", "idempotencyKey": "sample-bulk-key-03", "turns": [] }
  ]
}
```

---

## 6. Policy Catalogue & Decision Semantics (`1.0.0`)

Policies are configured in `src/main/resources/application.yml` (`callguard.policy.versions."1.0.0"`) with fallback defaults in `DefaultPolicySetFactory`:

| Policy ID | Category | Severity | Escalation | Rule Summary |
| --- | --- | --- | --- | --- |
| `FIN-001` | `FINANCIAL_GUARANTEE` | `CRITICAL` | `false` | Detects guaranteed return / risk-free / assured approval claims in `AGENT` turns while excluding explicit negation disclaimers (`not guaranteed`). |
| `PRI-001` | `PII_EXPOSURE` | `CRITICAL` | `false` | Detects SSNs, CVV/PIN/OTP secrets, bank account/routing numbers, and Luhn-valid 13–19 digit payment card PANs in `AGENT` turns while excluding masked `***-**-XXXX` / `ending in XXXX` references. |
| `DIS-001` | `MISSING_DISCLOSURE` | `HIGH` | `false` | Verifies both `CALL_RECORDING_NOTICE` and `AUTOMATED_OR_TERMS_DISCLAIMER` groups across `AGENT` turns. |
| `COE-001` | `COERCIVE_LANGUAGE` | `CRITICAL` | `true` | Detects arrest/seizure/ultimatum threats in `AGENT` turns; forces immediate escalation. |
| `ESC-001` | `ESCALATION_REQUIRED` | `HIGH` | `true` | Flags calls where a `CUSTOMER` turn requests a human/supervisor, reports fraud, or threatens legal/regulatory action without subsequent `AGENT` escalation acknowledgment. |

### Decision & Invariant Guarantees

- **Lifecycle States (`AuditStatus`)**: `PENDING` (`decision == null`), `COMPLETED` (`decision != null`), `FAILED` (`decision == null`, non-blank `failureReason`).
- **Decisions (`AuditDecision`)**:
  - `PASS`: Zero violations.
  - `FLAGGED`: Violations present, none requiring escalation (`CRITICAL` violations without escalation still result in `FLAGGED`, never `PASS`).
  - `ESCALATED`: One or more violations with `requiresEscalation == true`.

---

## 7. Security & PII Redaction

- **Cross-Category Violation Redaction (`PiiRedactor`)**: Applied both inside evaluators (`FIN-001`, `COE-001`, `ESC-001`, `PRI-001`) and as a final safeguard in `DeterministicPolicyEvaluationEngine.sanitizeViolationText` so SSNs, CVV/PIN/OTP codes, bank numbers, and Luhn-valid PANs are masked inside every stored `matchedExcerpt` and `explanation`.
- **Safe Error Responses (`GlobalExceptionHandler`)**: Returns structured `ApiErrorResponse` payloads with explicit `errorCode` values (`IDEMPOTENCY_CONFLICT`, `INVALID_TRANSCRIPT`, `UNKNOWN_POLICY_VERSION`, `VALIDATION_ERROR`, etc.) without exposing stack traces, SQL errors, or raw transcript text.
- **Container Hardening**: Runs as non-root `callguard:callguard` (`uid=100`, `gid=101`) with `spring.h2.console.enabled=false` in `application-docker.yml`.

---

## 8. Testing

### Automated JUnit 5 Suite (`src/test/java`)

64 automated unit, adversarial, invariant, concurrency, REST integration, and benchmark smoke tests across 12 test classes:

```powershell
mvn -B -o clean test
```

### Live HTTP Smoke Suite (`tests/smoke-test.ps1`)

Run against any live CallGuard instance (for example after `run-demo.ps1`):

```powershell
powershell -ExecutionPolicy Bypass -File .\tests\smoke-test.ps1 -BaseUrl http://localhost:8080
```

Sample payloads live in `tests/samples/` (`clean-call.json`, `violation-financial-pii.json`, `adversarial-escalation.json`, `conflicting-payload.json`, `bulk-mixed-batch.json`).

---

## 9. Benchmarks

The statistical benchmark harness (`src/main/java/com/callguard/benchmark/BenchmarkRunner.java`) executes 6 scenarios (`A`–`F`, deterministic seed `20261205`) with an unmeasured warm-up pass followed by **5 independent measured runs** against an isolated file-backed H2 database (`application-benchmark.yml`, `spring.main.web-application-type: none`).

Reproduce locally (requires Java 21 + Maven):

```powershell
mvn -B -o package -DskipTests
java -jar target\callguard-1.0.0.jar --spring.profiles.active=benchmark --callguard.benchmark.enabled=true
```

### Summary Results (5 Independent Runs per Scenario)

| Scenario | Concurrency | Req/Run | Median Throughput (req/s) | CV (%) | Median E2E p50 (ms) | Median E2E p95 (ms) | Eval p95 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **A (Baseline)** | 1 | 300 | `316.48` | `30.3%` | `3.050` | `5.054` | `0.291` |
| **B (Typical Workload)** | 8 | 1000 | `2051.01` | `23.1%` | `3.554` | `6.395` | `0.528` |
| **C (High Concurrency)** | 32 | 1200 | `2666.91` | `11.2%` | `6.715` | `34.712` | `0.278` |
| **D (Stress Workload)** | 64 | 1200 | `2575.49` | `11.2%` | `21.477` | `46.277` | `0.442` |
| **E (Idempotency Replay)** | 16 | 1000 | `5255.34` | `28.5%` | `2.380` | `7.046` | `0.354` |
| **F (Adversarial Workload)** | 8 | 400 | `1272.51` | `15.7%` | `5.536` | `10.383` | `1.572` |

- `100,000 calls/day` equals `~1.16 calls/sec` on average (`10x = 1,000,000 calls/day ≈ 11.57 calls/sec` average). Daily averages do not represent peak burst concurrency; single-node in-process throughput exceeded `2,051 req/s` median at 8 workers, while HTTP/Jackson serialization and multi-million-row H2 growth were not benchmarked.
- Detailed reports: [PERFORMANCE_REPORT.md](benchmarks/PERFORMANCE_REPORT.md), [benchmark-results.csv](benchmarks/benchmark-results.csv), [benchmark-runs.csv](benchmarks/benchmark-runs.csv), [benchmark-results.json](benchmarks/benchmark-results.json).

---

## 10. Known Limitations

1. **Transcript-Only Boundary**: CallGuard evaluates structured text turns, not raw audio waveforms or acoustic emotion.
2. **Deterministic Text-Rule Boundaries**: Regex, keyword-group, Luhn, and turn-sequence checks offer fast (`0.28–1.57 ms` p95) explainable auditing, but cannot reliably detect paraphrased intent, severe ASR transcription errors, sarcasm, or spoken-word digit sequences (`"four one one one..."`).
3. **Single-Node Storage & Locking**: Embedded file-based H2 and in-JVM `ReentrantLock[1024]` lock striping target single-node evaluation; multi-replica production scale requires migrating to a client-server RDBMS (e.g., PostgreSQL) and distributed idempotency coordination.
4. **Host Runtime for One-Command Scripts**: `run-demo.ps1` and `cleanup-demo.ps1` target Windows 11 with Windows PowerShell 5.1+ and Docker Desktop.
