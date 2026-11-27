# Event-Driven Workload — Reliable Queue-Driven Kubernetes Autoscaling

A **Java 21 / Spring Boot 3.5.6** event-driven microservice workload running on **Docker Desktop Kubernetes (`v1.36.1`)** and **KEDA `2.21.0`**, engineered to prevent unsafe autoscaling decisions when external queue-depth telemetry becomes unavailable (`HTTP 503`, timeouts), malformed, stale, or suffers bogus zero-collapse.

> **Current Validation Gate (`O5`):** **`HELD — REQUIRES REVISION`** ([`reports/o5-validation-report.md`](reports/o5-validation-report.md))  
> Acceptance (`AC-1..AC-4`: `4/4 PASS`), negative campaign (`NT-1..NT-5`: `5/5 PASS`), unit suites (`51/51 PASS`), and recovery (`R1..R3`: `3/3 PASS`) succeeded; project is held pending remediation of prolonged false-zero expiration (`F5` / `S5` past `~30s`) and completion of `>=30`-sample HTTP latency/error benchmarks + external review sign-off.

---

## 1. Problem Statement & Motivation

Event-driven autoscalers dynamically scale workers using queue-depth metrics. In failure modes (`HTTP 503`, upstream stalls, invalid JSON, frozen caches, or sudden false `0` payloads while jobs are still queued), direct KEDA metric scraping without semantic reliability checks can stall scaling or scale workers down to `0` while queued jobs continue accumulating in Redis (`O2_BASELINE` scaled to `0` workers under `S5_FALSE_ZERO`, leaving `42` unfinished jobs in `R2`).

**Event-Driven Workload** adds an explicit **Metric Reliability Adapter** (`NORMAL`, `DEGRADED`, `RECOVERING` state machine + freshness/drop validation + HTTP `503` propagation) paired with native **KEDA `2.21.0` `spec.fallback`** (`failureThreshold: 3`, `replicas: 2`, `behavior: currentReplicasIfHigher`) without modifying KEDA source code.

---

## 2. System Architecture

```mermaid
flowchart LR
    Client["Client / Load Script"] -->|POST /api/jobs, /batch| P["workload-producer (:8080)"]
    P -->|RPUSH jobs| R[("redis:7-alpine (:6379)")]
    R -->|BLPOP jobs + SETNX locks| W["worker-service (worker-deployment, 1..10 pods)"]
    W -->|Retry exhausted| DLQ[("jobs:dlq in Redis")]
    R -->|LLEN jobs| MS["metric-source (:8080)"]
    MS -->|Poll /health & /metrics/queue-depth every 2s| MRA["metric-reliability-adapter (:8080)\nState Machine: NORMAL / DEGRADED / RECOVERING"]
    MRA -->|GET /api/v1/keda/queue-depth every 5s| KEDA["KEDA 2.21.0\nmetrics-api + Fallback (3 -> 2 pods)"]
    KEDA -->|External Metric & Fallback| HPA["HPA (keda-hpa-worker-scaledobject)"]
    HPA -->|Scales Replicas 1..10| W
```

### Maven Modules (`8` Reactor Projects / `7` Child Modules)

| Module | Responsibility |
| --- | --- |
| [`pom.xml`](pom.xml) | Parent Spring Boot `3.5.6` / Java `21` Maven POM |
| [`reliability-core/`](reliability-core/pom.xml) | Domain DTOs, `MetricFreshnessValidator`, `ScalingPolicyCalculator`, `ReliabilityStateMachine` |
| [`workload-producer/`](workload-producer/pom.xml) | Producer REST API (`POST /api/jobs`, `/api/jobs/batch`, `GET /api/jobs/stats`, `/health`) |
| [`worker-service/`](worker-service/pom.xml) | Concurrent `BLPOP` Redis consumer, two-stage `SETNX` idempotency, retries (`3`), DLQ routing |
| [`metric-source/`](metric-source/pom.xml) | Live Redis `LLEN` exporter + controlled fault injection (`503`, `latency`, `malformed`, `stale`, `false-zero`) |
| [`metric-reliability-adapter/`](metric-reliability-adapter/pom.xml) | Scheduled health/metric observer, audit history (`/api/reliability/transitions`), KEDA `metrics-api` provider |
| [`negative-test-campaign/`](negative-test-campaign/pom.xml) | JUnit 5 & live Kubernetes `NT-1..NT-5` negative test suite (`KubernetesNegativeCampaignSuiteIT`) |
| [`kpi-evaluation/`](kpi-evaluation/pom.xml) | Six-KPI framework (`KPI-1..KPI-6`), percentiles (`p50/p95/p99`), SHA-256 frozen `KPI2-RUBRIC-v1.0.0` |

---

## 3. Setup, Build & Execution Instructions

### Prerequisites
- Windows + PowerShell, Docker Desktop (`linux/amd64` with Kubernetes enabled on context `docker-desktop`), **KEDA `2.21.0`** pre-installed in namespace `keda`
- Oracle **JDK 21** (`C:\Program Files\Java\jdk-21`) & **Apache Maven 3.9.16** (`C:\apache-maven-3.9.16`)

### Build, Deploy & Run
```powershell
cd A:\Event-Driven-Workload
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"

# 1. Run offline unit test suite across all 8 Maven projects
cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o test"

# 2. Build local ':1.0' images & import into desktop-control-plane containerd
.\scripts\build-images.ps1

# 3. Validate & deploy authoritative Kubernetes + KEDA manifests
Get-ChildItem kubernetes\*.yaml | ForEach-Object { kubectl apply --dry-run=client -f $_.FullName | Out-Null }
.\scripts\deploy.ps1
.\scripts\verify-keda.ps1

# 4. Port-forward services & run workload / fault / recovery / acceptance tests
Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/workload-producer 8081:8080" -WindowStyle Hidden
Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/metric-source 8082:8080" -WindowStyle Hidden
Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/metric-reliability-adapter 8083:8080" -WindowStyle Hidden
Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/worker-service 8084:8080" -WindowStyle Hidden

.\scripts\run-load.ps1 -Count 45 -ProducerUrl http://localhost:8081 -SleepMs 2500
.\scripts\inject-failure.ps1 -Mode 503 -MetricSourceUrl http://localhost:8082 -AdapterUrl http://localhost:8083
.\scripts\recover.ps1 -MetricSourceUrl http://localhost:8082 -AdapterUrl http://localhost:8083

# 5. Automated live suites (AC-1..AC-4 & NT-1..NT-5)
.\scripts\run-o4-acceptance.ps1
cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o -pl negative-test-campaign -Dk8s.it=true test"
```

---

## 4. Measured Experimental & Test Results

All metrics below come exclusively from executed runs archived in [`reports/`](reports/):

- **Normal Queue Scaling (`D1..D5`, [`normal-scaling-summary.json`](reports/normal-scaling-summary.json)):** Scaled dynamically across queue depths `0, 10, 30, 70, 100` -> `1, 1, 3, 6, 9` worker replicas (`210/210` unique jobs processed, `0` DLQ, floor `>= 1` maintained).
- **Controlled Fault Scenarios (`F1..F5`, [`metric-failure-summary.json`](reports/metric-failure-summary.json)):** `F1` (`503`), `F2` (`3500ms` timeout), `F3` (malformed JSON), and `F4` (`60s` stale) **PASSED** (`NotTreatedAsValidZero=true`, `SawKedaFallback=true`, `70/70` unique jobs). **`F5` (extended false-zero) FAILED** (`NotTreatedAsValidZero=false`, `SawKedaFallback=false` past `~30s`).
- **Recovery (`R1..R3`, [`recovery-summary.json`](reports/recovery-summary.json)):** All `3` scenarios restored `NORMAL`, cleared `Fallback=False`, and completed `75/75` unique jobs (`dlq=0`, `0` duplicates).
- **O2 Baseline vs. O3 Candidate (`S1..S5`, `20` paired runs, [`baseline-vs-candidate.csv`](reports/baseline-vs-candidate.csv)):**
  - Failure detection improved from `N/A` (undetected) to **`4,078.1 ms`** mean (`4,023..4,216 ms`).
  - Unsafe scaling decisions dropped from **`2.4`** (`O2_BASELINE`, peak `9` on `S5` with `0` workers and `42` unfinished jobs in `R2`) to **`0.5`** (`O3_CANDIDATE`, `min=1`, `0` lost jobs).
  - Ablation (`8` runs, [`ablation-results.csv`](reports/ablation-results.csv)) confirmed native KEDA fallback alone (`ABL-1`) remained blind to `S5_FALSE_ZERO` (`Unsafe=6`), while adapter-only without fallback (`ABL-2`) collapsed to `0` workers after `30s` (`Unsafe=5`).
  - Sensitivity (`6` runs, [`sensitivity-results.csv`](reports/sensitivity-results.csv)) maintained `0` lost jobs and `0` unsafe decisions across `QD=20/60/100` and `FT=1/1, 2/3, 4/5`.
- **Negative Campaign (`NT-1..NT-5`, [`negative-test-results.csv`](reports/negative-test-results.csv)):** **`5/5 PASS`** (`45/45`, `75/75`, `100/100` unique jobs, `dlq=0`, `minWorkerSpec >= 1`).
- **Acceptance Validation (`AC-1..AC-4`, [`acceptance-test-results.csv`](reports/acceptance-test-results.csv)):** **`4/4 PASS`** (`detectMs=3121`, `fallbackMs=35085`, `workersConsumedDuringOutage=True`, `recoveryMs=12965`, `65/65` unique jobs, `dlq=0`).
- **Unit Test Suite (`mvn -o test`):** **`51/51 PASS`** across all `8` Maven reactor projects (`0` failures, `0` skipped).

---

## 5. Known Limitations

1. **False-Zero `30s` Confirmation Window (`F5` / `S5`):** `MetricFreshnessValidator` clears `FALSE_ZERO_ANOMALY` after `FALSE_ZERO_CONFIRMATION_POLLS=15` (`~30s` at `2s` polling) without checking `worker-service /api/worker/stats` or Redis directly (`KPI-1 = FAIL`).
2. **Statistical KPI Benchmarks Pending (`KPI-2..KPI-6`):** [`o2-vs-o3-comparison.md`](reports/kpi/comparison/o2-vs-o3-comparison.md) records `INSUFFICIENT_EVIDENCE` until `>= 30` non-warmup per-condition HTTP latency/error trials and dual-rater `KPI-2` scoring sheets are executed.
3. **Standby Capacity & Cold-Start Latency:** `minReplicaCount=1` (`~183.7 MB` baseline memory) trades pure scale-to-zero idle savings for availability; new worker JVM pods take `~20–35s` under multi-pod CPU saturation (`531.13%` aggregate CPU at `D5`).
4. **Single-Instance Redis & Missing `metrics-server`:** Single `redis:7-alpine` deployment (no Sentinel HA); CPU/memory stats collected via `crictl stats`.
5. **Independent Review Pending:** [`reports/independent-review-checklist.md`](reports/independent-review-checklist.md) awaits external supervisor sign-off.

---

## 6. Documentation Index

- **Planning & Status:** [`docs/PROJECT_PLAN.md`](docs/PROJECT_PLAN.md) | [`docs/DEVELOPMENT_STATUS.md`](docs/DEVELOPMENT_STATUS.md)
- **Architecture & Protocols:** [`docs/SYSTEM_ARCHITECTURE.md`](docs/SYSTEM_ARCHITECTURE.md) | [`reports/interface-contracts.md`](reports/interface-contracts.md) | [`docs/KEDA_PROTOCOL.md`](docs/KEDA_PROTOCOL.md) | [`docs/RELIABILITY_STATE_MACHINE.md`](docs/RELIABILITY_STATE_MACHINE.md)
- **Guides & Runbooks:** [`docs/OPERATING_GUIDE.md`](docs/OPERATING_GUIDE.md) | [`docs/FAILURE_AND_RECOVERY_GUIDE.md`](docs/FAILURE_AND_RECOVERY_GUIDE.md) | [`docs/KUBERNETES_DEPLOYMENT.md`](docs/KUBERNETES_DEPLOYMENT.md) | [`docs/TESTING_GUIDE.md`](docs/TESTING_GUIDE.md)
- **Evaluation, Results & Demo:** [`docs/EXPERIMENTAL_METHODOLOGY.md`](docs/EXPERIMENTAL_METHODOLOGY.md) | [`docs/RESULTS_AND_DISCUSSION.md`](docs/RESULTS_AND_DISCUSSION.md) | [`docs/LIMITATIONS_AND_FUTURE_WORK.md`](docs/LIMITATIONS_AND_FUTURE_WORK.md) | [`docs/DEMO_SCRIPT.md`](docs/DEMO_SCRIPT.md)
- **Final Validation & Checklist:** [`reports/o5-validation-report.md`](reports/o5-validation-report.md) | [`reports/traceability-matrix.csv`](reports/traceability-matrix.csv) | [`reports/final-submission-checklist.md`](reports/final-submission-checklist.md)
#   E v e n t - D r i v e n - W o r k l o a d  
 