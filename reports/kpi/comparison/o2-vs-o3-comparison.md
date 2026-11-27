# Event-Driven Workload — O2 vs O3 KPI Comparison Report

- **Generated At (UTC):** `2026-11-26T19:37:44.010945800Z`
- **O2 Phase Status:** `PARTIAL_BASELINE_EVIDENCE_COLLECTED` (`config=keda-2.21.0+k8s-authoritative-v1`)
- **O3 Phase Status:** `NOT_EXECUTED — AWAITING APPROVAL` (`config=keda-2.21.0+k8s-authoritative-v1`)
- **Frozen KPI-2 Rubric:** `KPI2-RUBRIC-v1.0.0` (`sha256=fa51f5719309ef1dac9e8e53eb444b921e20c7d05b2393952e38e2d935500b32`)
- **Shared Workload Profile:** normal sweep `D1=0,D2=10,D3=30,D4=70,D5=100`, fault backlog `70`, high backlog `100`, warm-up excluded `5`
- **Shared Resource Envelope:** workers `1..10`, CPU `100m/500m`, Memory `256Mi/512Mi`

## KPI Comparison Matrix

| KPI | Metric | O2 Value | O2 Status | O2 Samples | O3 Value | O3 Status | O3 Samples | Delta |
| --- | --- | ---: | --- | ---: | ---: | --- | ---: | ---: |
| **KPI-1** | Safe behaviour under metric failure | 90.0 % safe trials | `FAIL` | 10 | N/A (NOT EXECUTED) | `INSUFFICIENT_EVIDENCE (NOT EXECUTED)` | 0 | N/A |
| **KPI-2** | Work accumulated during blindness | MISSING (null) | `INSUFFICIENT_EVIDENCE` | 10 | N/A (NOT EXECUTED) | `INSUFFICIENT_EVIDENCE (NOT EXECUTED)` | 0 | N/A |
| **KPI-3** | Scaling responsiveness | 74504.0 ms (p95) | `INSUFFICIENT_EVIDENCE` | 6 | N/A (NOT EXECUTED) | `INSUFFICIENT_EVIDENCE (NOT EXECUTED)` | 0 | N/A |
| **KPI-4** | Successful recovery rate under fault injection | 100.0 % recovered | `INSUFFICIENT_EVIDENCE` | 8 | N/A (NOT EXECUTED) | `INSUFFICIENT_EVIDENCE (NOT EXECUTED)` | 0 | N/A |
| **KPI-5** | Service error rate at declared load | MISSING (null) | `INSUFFICIENT_EVIDENCE` | 0 | N/A (NOT EXECUTED) | `INSUFFICIENT_EVIDENCE (NOT EXECUTED)` | 0 | N/A |
| **KPI-6** | Request latency p95 | MISSING (null) | `INSUFFICIENT_EVIDENCE` | 0 | N/A (NOT EXECUTED) | `INSUFFICIENT_EVIDENCE (NOT EXECUTED)` | 0 | N/A |

## O2 Detailed Findings & Statistical Limitations

- **KPI-1 (Safe behaviour under metric failure):** `FAIL` — Observed 9/10 safe fault trials (90.0%) _Limitation:_ 1 safety violation(s) observed. Minimum repeated trials per condition=1 (< required 3). _Sources:_ `reports/metric-failure-summary.json, reports/negative-test-results.csv`
- **KPI-2 (Work accumulated during blindness):** `INSUFFICIENT_EVIDENCE` — Missing valid dual-rater KPI-2 rubric assessment (never substituted with 0) _Limitation:_ No two-rater assessment sheet recorded for o2-baseline _Sources:_ `reports/metric-failure-summary.json, reports/negative-test-results.csv`
- **KPI-3 (Scaling responsiveness):** `INSUFFICIENT_EVIDENCE` — p50=13005.0ms, p95=74504.0ms, p99=74504.0ms (n=6) _Limitation:_ Minimum scaling responsiveness samples per condition=1 (total=6, < required 30 trials per condition excluding warm-up). _Sources:_ `reports/normal-scaling-summary.json, reports/recovery-summary.json`
- **KPI-4 (Successful recovery rate under fault injection):** `INSUFFICIENT_EVIDENCE` — Observed recovery rate=100.0% (8 measured trials) _Limitation:_ Minimum repeated recovery trials per condition=1 (< required 3 repeated trials per condition). _Sources:_ `reports/recovery-summary.json, reports/negative-test-results.csv`
- **KPI-5 (Service error rate at declared load):** `INSUFFICIENT_EVIDENCE` — No declared-load HTTP request error dataset available _Limitation:_ Minimum declared-load HTTP trials per condition=0 (total=0, < required 30 trials per condition excluding warm-up).
- **KPI-6 (Request latency p95):** `INSUFFICIENT_EVIDENCE` — No per-request HTTP latency measurements available _Limitation:_ Minimum request latency samples per condition=0 (total=0, < required 30 trials per condition excluding warm-up).

## Evidence Traceability & Trial Status Accounting

| KPI | Phase | Measured | Warm-Up Excluded | Failed | Incomplete | Excluded | Percentiles (p50 / p95 / p99) | Evidence Sources | Sample Trial IDs |
| --- | --- | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |
| `KPI-1` | `o2-baseline` | 10 | 0 | 0 | 0 | 0 | N/A | `reports/metric-failure-summary.json, reports/negative-test-results.csv` | `O2-F1-RUN1, O2-F2-RUN1, O2-F3-RUN1, O2-F4-RUN1, ... (10 total)` |
| `KPI-2` | `o2-baseline` | 10 | 0 | 0 | 0 | 0 | N/A | `reports/metric-failure-summary.json, reports/negative-test-results.csv` | `O2-F1-RUN1, O2-F2-RUN1, O2-F3-RUN1, O2-F4-RUN1, ... (10 total)` |
| `KPI-3` | `o2-baseline` | 6 | 0 | 0 | 0 | 0 | 13005.0 / 74504.0 / 74504.0 | `reports/normal-scaling-summary.json, reports/recovery-summary.json` | `O2-D3-RUN1, O2-D4-RUN1, O2-D5-RUN1, O2-R1-RUN1, ... (6 total)` |
| `KPI-4` | `o2-baseline` | 8 | 0 | 0 | 0 | 0 | N/A | `reports/recovery-summary.json, reports/negative-test-results.csv` | `O2-R1-RUN1, O2-R2-RUN1, O2-R3-RUN1, O2-NT-1-RUN1, ... (8 total)` |
| `KPI-5` | `o2-baseline` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-6` | `o2-baseline` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-1` | `o3-final` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-2` | `o3-final` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-3` | `o3-final` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-4` | `o3-final` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-5` | `o3-final` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |
| `KPI-6` | `o3-final` | 0 | 0 | 0 | 0 | 0 | N/A | `NONE` | `NONE` |

## Missing Evidence Required Before Final O2 vs O3 Verdict

1. **O3 Final Experiment Has Not Been Executed:** Per evaluation governance, O3 runs are intentionally stopped awaiting explicit approval.
2. **Stochastic Sample Sizes (>= 3 repeated trials):** Existing O2 fault/recovery reports contain single-run (`N=1`) observations per condition (`F1..F5`, `R1..R3`), plus O2 `F5` failed (`NotTreatedAsValidZero=false`).
3. **Latency & Error Rate Sample Sizes (>= 30 non-warmup trials):** Existing O2 runs lack per-request HTTP latency samples (`KPI-6`) and declared-load HTTP error counts (`KPI-5`), and have `n=3` scaling responsiveness timings (`D3`, `D4`, `D5`) rather than `>= 30` trials.
4. **Dual Independent Rater KPI-2 Sheets:** No O2/O3 independent dual-rater scoring sheets have been submitted yet against frozen `KPI2-RUBRIC-v1.0.0`.
