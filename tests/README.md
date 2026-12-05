# CallGuard Test Package

CallGuard uses two complementary verification layers:

1. **Automated Maven JUnit 5 Suite (`src/test/java`)**:
   - **60 tests** across 11 test classes covering unit policy evaluation, adversarial generalization, mandatory domain/persistence invariants, multi-threaded idempotency & concurrency, retry recovery, policy re-evaluation lineage, bulk partial-failure isolation, DB-side analytics, MockMvc REST integration, and benchmark harness smoke checks.
   - Run all automated tests:
     ```powershell
     mvn -B -o clean test
     ```

2. **Root Sample Corpus & Live HTTP Smoke Verification (`tests/`)**:
   - `tests/samples/` contains realistic JSON payloads matching `SubmitAuditHttpRequest` and `BulkAuditRequest`.
   - `tests/smoke-test.ps1` verifies readiness, clean `PASS`, violation `FLAGGED` + PII redaction, idempotent `200 OK` replay, `409 Conflict` on mismatched payload, `ESCALATED` trigger handling, and aggregate analytics against a running CallGuard instance.
   - Prerequisites: Windows PowerShell 5.1+ (built into Windows 11) and a running CallGuard server on `http://localhost:8080` (or custom `-BaseUrl`).
   - Run against a running instance:
     ```powershell
     powershell -ExecutionPolicy Bypass -File tests/smoke-test.ps1 -BaseUrl http://localhost:8080
     ```
