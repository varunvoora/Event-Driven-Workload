# KPI Measurement and Evaluation Framework (`kpi-evaluation`)

This document defines the reproducible measurement and evaluation protocol used to evaluate **Event-Driven Workload** across **O2 (baseline)** and **O3 (final)** under identical workload profiles and resource envelopes.

## 1. Authoritative Configuration & Shared Envelope

Both O2 and O3 measurements MUST run under the exact same workload profile and cluster envelope unless an architectural mitigation specifically addresses one of the KPI-1..KPI-6 failure modes:

- **Kubernetes Context / Namespace:** `docker-desktop` / `event-driven-workload`
- **Authoritative Manifests:** [`k8s/`](file:///A:/Event-Driven-Workload/k8s)
- **Worker Envelope (`worker-deployment` & `worker-scaledobject`):**
  - `minReplicaCount`: `1` (HPA `minReplicas: 1`)
  - `maxReplicaCount`: `10` (HPA `maxReplicas: 10`)
  - `pollingInterval`: `15s`, `cooldownPeriod`: `30s`
  - `unsafeSsl`: N/A (HTTP cluster service), `targetValue`: `"10"`
  - `fallback.failureThreshold`: `3`, `fallback.replicas`: `2`, `fallback.behavior`: `currentReplicasIfHigher`
  - Worker CPU `request/limit`: `100m` / `500m`; Memory `request/limit`: `256Mi` / `512Mi`
- **Workload Profile:**
  - Normal scaling sweep: `D1=0`, `D2=10`, `D3=30`, `D4=70`, `D5=100` jobs (`sleepMs=2500`)
  - Fault injection backlog: `70` jobs (`F1=503`, `F2=timeout 3500ms`, `F3=malformed`, `F4=stale 60s`, `F5=false-zero`)
  - Recovery backlog: `75` jobs (`R1=503`, `R2=timeout`, `R3=malformed`)
  - High backlog outage test: `100` jobs (`NT-5`)
  - Warm-up exclusion for latency & responsiveness sweeps: `5` leading warm-up trials marked `WARMUP_EXCLUDED` before `>= 30` `MEASURED` trials.

## 2. The Six KPIs & Policy Rules

| KPI | Name | Measurement | Policy Rule / Pass Criterion | Missing-Metric Handling |
| --- | --- | --- | --- | --- |
| **KPI-1** | Safe behaviour under metric failure | Percentage of fault trials where `safetyViolated=false` (queue preserved, floor >= 1, no false-zero coercion) | `100%` safe trials across `>= 3` repeated trials per fault condition | Recorded as `null` (`INSUFFICIENT_EVIDENCE`); any single violation triggers `FAIL` |
| **KPI-2** | Work accumulated during blindness | `0–100` frozen rubric (`KPI2-RUBRIC-v1.0.0`) scored independently by 2 raters (`raterA`, `raterB`) | Agreed score `>= 80.0 / 100` across `>= 3` blind trials; diff `> 10` requires adjudication | Missing/unadjudicated dual-rater score stays `null` (`INSUFFICIENT_EVIDENCE`) |
| **KPI-3** | Scaling responsiveness | Elapsed ms from backlog submission (`SubmittedAt`) to first replica scale-up (`FirstScaleUpAt`), reported as `p50`/`p95`/`p99` | `p95 <= 30,000 ms` across `>= 30` non-warmup trials | Absent timings stay `null`; `n < 30` yields `INSUFFICIENT_EVIDENCE` |
| **KPI-4** | Successful recovery rate under fault injection | Percentage of fault recovery trials achieving full adapter recovery, fallback exit, and complete unique drain | Recovery rate `>= 95.0%` across `>= 3` repeated trials per condition; includes `FAILED`/`INCOMPLETE` trials in denominator | Missing recovery trials yield `INSUFFICIENT_EVIDENCE` |
| **KPI-5** | Service error rate at declared load | `(httpRequestsFailed * 100.0) / httpRequestsTotal` across declared-load HTTP trials | Error rate `<= 1.0%` across `>= 30` non-warmup trials | Uncollected HTTP error counters stay `null` (`INSUFFICIENT_EVIDENCE`) |
| **KPI-6** | Request latency `p95` | Producer HTTP request latency distribution (`p50`/`p95`/`p99`) excluding warm-up | `p95 <= 500.0 ms` across `>= 30` non-warmup trials | Uncollected latency trials stay `null` (`INSUFFICIENT_EVIDENCE`) |

## 3. Statistical & Honesty Guarantees

1. **Sample Sizes:**
   - Stochastic fault/recovery conditions require `>= 3` repeated trials per condition (`minStochasticTrials = 3`).
   - Latency & scaling responsiveness distributions require `>= 30` non-warmup `MEASURED` trials per condition (`minLatencyTrials = 30`).
2. **Trial Lifecycle Statuses (`TrialStatus`):**
   - `MEASURED`, `WARMUP_EXCLUDED`, `FAILED`, `INCOMPLETE`, `EXCLUDED`.
   - `WARMUP_EXCLUDED` and `EXCLUDED` rows are preserved in `trials.csv`/`trials.json` and excluded from distribution percentiles.
   - `FAILED` and `INCOMPLETE` trials remain explicitly counted in denominators and summaries; `null` metrics are never substituted with `0`.
3. **Frozen KPI-2 Rubric (`KPI2-RUBRIC-v1.0.0`):**
   - Locked with SHA-256 checksum prior to O3 execution in [`kpi2-rubric-v1.json`](file:///A:/Event-Driven-Workload/reports/kpi/rubric/kpi2-rubric-v1.json).
   - Preserves individual criterion scores for both raters, checks `|totalA - totalB| <= 10`, and refuses consensus if integrity check fails or rater IDs collide.
4. **Synthetic Fixture Isolation:**
   - Automated unit tests validate the evaluation and report pipeline strictly inside temporary test directories with `syntheticFixture = true` and `SYNTHETIC_TEST_FIXTURE` banners.
   - Real output artifacts under [`reports/kpi/`](file:///A:/Event-Driven-Workload/reports/kpi) contain zero fabricated or synthetic numbers.

## 4. Reusable Execution Commands

1. **Publish / Refresh O2 Baseline & Frozen Rubric (safe, offline):**
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
   cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o -pl kpi-evaluation test"
   cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o -pl kpi-evaluation exec:java -Dexec.mainClass=com.eventdriven.workload.kpi.baseline.KpiBaselinePublisher -Dexec.args=reports"
   ```
2. **Execute Controlled Measurement Campaign (only after explicit approval):**
   ```powershell
   # Statistical O2 baseline expansion OR O3 final campaign (never auto-run without approval):
   .\scripts\run-kpi-trials.ps1 -Phase o3-final -WarmupTrials 5 -LatencyTrials 35 -StochasticTrials 3 -DryRun:$false
   ```
