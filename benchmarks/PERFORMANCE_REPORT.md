# CallGuard Statistical Performance Benchmark Report

- **Generated At**: 2026-12-05T10:54:53.935415800Z
- **Deterministic Seed**: `20261205`
- **Independent Runs per Scenario**: `5`
- **Java**: 21.0.9 (Oracle Corporation)
- **OS / CPU**: Windows 11 (amd64), 16 logical cores, Max Heap 3944 MB
- **Database**: H2 2.3.232 (2024-08-11) (Hikari maxPool=20, Hibernate batch_size=50)
- **Policy Version**: `1.0.0`

## Statistical Methodology

Each scenario performs an unmeasured warm-up pass followed by N independent measured runs. Between runs, all audit tables are cleared (and Scenario E re-seeds its 20-key idempotency pool). Per-request latency quantiles (p50, p95, p99, max) are exact nearest-rank values per run. Cross-run tables report median, mean, sample standard deviation (N-1), min, max, and CV% across the N runs; confidence intervals are intentionally omitted because N=5 is too small for normal-theory CI reliability.

## Aggregated Scenario Results (Across 5 Independent Runs)

| Scenario | Workers | Req/Run | Median rps | Mean rps | StdDev rps | Min–Max rps | CV (%) | Median p50 (ms) | Median p95 (ms) | p95 Range (ms) | Median p99 (ms) | Eval p95 (ms) | Correctness |
| --- | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | ---: | --- | ---: | ---: | :---: |
| A (Baseline) | 1 | 300 | 316.48 | 295.55 | 89.47 | 180.43–416.73 | 30.3% | 3.050 | 5.054 | 3.560–8.480 | 7.212 | 0.291 | PASS |
| B (Typical Workload) | 8 | 1000 | 2051.01 | 2027.78 | 468.97 | 1328.18–2602.56 | 23.1% | 3.554 | 6.395 | 4.116–11.325 | 11.928 | 0.528 | PASS |
| C (High Concurrency) | 32 | 1200 | 2666.91 | 2731.36 | 305.51 | 2503.91–3261.90 | 11.2% | 6.715 | 34.712 | 26.875–44.849 | 63.062 | 0.278 | PASS |
| D (Stress Workload) | 64 | 1200 | 2575.49 | 2464.08 | 275.64 | 2138.41–2762.83 | 11.2% | 21.477 | 46.277 | 40.876–62.065 | 60.185 | 0.442 | PASS |
| E (Idempotency Replay) | 16 | 1000 | 5255.34 | 4542.72 | 1293.83 | 2378.75–5487.65 | 28.5% | 2.380 | 7.046 | 6.021–9.460 | 10.782 | 0.354 | PASS |
| F (Adversarial Workload) | 8 | 400 | 1272.51 | 1218.17 | 191.37 | 888.97–1364.73 | 15.7% | 5.536 | 10.383 | 10.115–13.209 | 17.045 | 1.572 | PASS |

## Target Assessment (100k/day = 1.16 req/s; 10x = 1M/day = 11.57 req/s)

- **Scenario A**: median `316.48 req/s` (`273.4x` of 100k/day avg; `27.3x` of 10x daily avg), median E2E p95 `5.054 ms` (range `3.560–8.480 ms`).
- **Scenario B**: median `2051.01 req/s` (`1772.1x` of 100k/day avg; `177.2x` of 10x daily avg), median E2E p95 `6.395 ms` (range `4.116–11.325 ms`).
- **Scenario C**: median `2666.91 req/s` (`2304.2x` of 100k/day avg; `230.4x` of 10x daily avg), median E2E p95 `34.712 ms` (range `26.875–44.849 ms`).
- **Scenario D**: median `2575.49 req/s` (`2225.2x` of 100k/day avg; `222.5x` of 10x daily avg), median E2E p95 `46.277 ms` (range `40.876–62.065 ms`).
- **Scenario E**: median `5255.34 req/s` (`4540.6x` of 100k/day avg; `454.1x` of 10x daily avg), median E2E p95 `7.046 ms` (range `6.021–9.460 ms`).
- **Scenario F**: median `1272.51 req/s` (`1099.5x` of 100k/day avg; `109.9x` of 10x daily avg), median E2E p95 `10.383 ms` (range `10.115–13.209 ms`).

## Per-Run Measurements

| Scenario | Run | Throughput (req/s) | E2E p50 (ms) | E2E p95 (ms) | E2E p99 (ms) | GC Count / ms | Blocked ms | Max Hikari Wait | Audits | Violations | Pass |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: |
| A | 1 | 180.43 | 5.323 | 8.480 | 11.587 | 0 / 0 | 0 | 0 | 300 | 145 | PASS |
| A | 2 | 241.55 | 3.879 | 6.096 | 7.924 | 1 / 7 | 0 | 0 | 300 | 133 | PASS |
| A | 3 | 316.48 | 3.050 | 4.454 | 4.995 | 1 / 9 | 0 | 0 | 300 | 121 | PASS |
| A | 4 | 322.58 | 2.843 | 5.054 | 7.212 | 0 / 0 | 0 | 0 | 300 | 159 | PASS |
| A | 5 | 416.73 | 2.276 | 3.560 | 4.244 | 0 / 0 | 0 | 0 | 300 | 130 | PASS |
| B | 1 | 1328.18 | 5.052 | 11.325 | 19.627 | 3 / 19 | 3 | 3 | 1000 | 487 | PASS |
| B | 2 | 1913.90 | 3.710 | 7.834 | 11.991 | 3 / 18 | 2 | 0 | 1000 | 479 | PASS |
| B | 3 | 2051.01 | 3.554 | 6.385 | 11.349 | 1 / 7 | 0 | 0 | 1000 | 472 | PASS |
| B | 4 | 2243.24 | 3.217 | 6.395 | 9.742 | 1 / 7 | 0 | 0 | 1000 | 482 | PASS |
| B | 5 | 2602.56 | 2.829 | 4.116 | 11.928 | 2 / 17 | 0 | 0 | 1000 | 530 | PASS |
| C | 1 | 2666.91 | 9.128 | 30.061 | 51.107 | 2 / 19 | 98 | 17 | 1200 | 576 | PASS |
| C | 2 | 2550.77 | 7.637 | 34.712 | 79.801 | 1 / 11 | 11 | 12 | 1200 | 612 | PASS |
| C | 3 | 2503.91 | 6.353 | 44.849 | 73.246 | 1 / 11 | 36 | 12 | 1200 | 605 | PASS |
| C | 4 | 2673.30 | 5.670 | 40.419 | 63.062 | 1 / 14 | 0 | 12 | 1200 | 608 | PASS |
| C | 5 | 3261.90 | 6.715 | 26.875 | 42.432 | 1 / 13 | 36 | 11 | 1200 | 617 | PASS |
| D | 1 | 2138.41 | 26.024 | 62.065 | 80.277 | 2 / 25 | 1 | 44 | 1200 | 951 | PASS |
| D | 2 | 2762.83 | 20.712 | 40.876 | 57.980 | 2 / 21 | 0 | 44 | 1200 | 967 | PASS |
| D | 3 | 2637.05 | 21.477 | 46.277 | 60.185 | 1 / 9 | 1 | 44 | 1200 | 980 | PASS |
| D | 4 | 2575.49 | 21.255 | 41.577 | 53.382 | 2 / 25 | 0 | 44 | 1200 | 937 | PASS |
| D | 5 | 2206.65 | 25.441 | 50.544 | 67.331 | 2 / 28 | 0 | 44 | 1200 | 960 | PASS |
| E | 1 | 2378.75 | 4.335 | 9.460 | 112.520 | 0 / 0 | 522 | 0 | 20 | 13 | PASS |
| E | 2 | 4303.85 | 3.157 | 7.046 | 9.156 | 0 / 0 | 0 | 7 | 20 | 11 | PASS |
| E | 3 | 5288.01 | 2.378 | 6.227 | 10.782 | 1 / 8 | 0 | 0 | 20 | 14 | PASS |
| E | 4 | 5487.65 | 2.380 | 6.021 | 8.990 | 0 / 0 | 0 | 0 | 20 | 14 | PASS |
| E | 5 | 5255.34 | 1.782 | 8.337 | 13.708 | 0 / 0 | 0 | 0 | 20 | 14 | PASS |
| F | 1 | 888.97 | 8.871 | 13.209 | 17.818 | 1 / 4 | 0 | 0 | 400 | 642 | PASS |
| F | 2 | 1334.53 | 5.061 | 11.069 | 17.045 | 1 / 9 | 0 | 0 | 400 | 664 | PASS |
| F | 3 | 1272.51 | 5.575 | 10.383 | 14.827 | 1 / 10 | 0 | 0 | 400 | 655 | PASS |
| F | 4 | 1230.12 | 5.536 | 10.115 | 20.294 | 1 / 14 | 0 | 0 | 400 | 667 | PASS |
| F | 5 | 1364.73 | 5.160 | 10.205 | 12.761 | 0 / 0 | 0 | 0 | 400 | 602 | PASS |
