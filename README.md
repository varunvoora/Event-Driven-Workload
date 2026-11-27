# Event-Driven Workload — Reliable Queue-Driven Kubernetes Autoscaling

- **Workspace:** `A:\Event-Driven-Workload`
- **Stack:** Java `21.0.2`, Spring Boot `3.5.6`, Maven `3.9.16`, Redis (`redis:7-alpine`), Docker Desktop Kubernetes (`v1.36.1`), KEDA `2.21.0`
- **O5 Validation Status:** **`HELD — REQUIRES REVISION`** (see [`reports/o5-validation-report.md`](file:///A:/Event-Driven-Workload/reports/o5-validation-report.md) — `AC-1..AC-4`: `4/4 PASS`, `NT-1..NT-5`: `5/5 PASS`, `51/51` Surefire unit tests pass; held due to `F5` extended false-zero safety guardrail failure after `~30s` and incomplete statistical `KPI-2..KPI-6` / unreviewed checklist).

---

## 1. Problem Statement & Motivation

External-metric Kubernetes autoscalers (such as KEDA `metrics-api`) scale worker deployments dynamically from queue-depth telemetry. When a metric source fails (`HTTP 503` or read timeout), returns malformed JSON, freezes timestamps/sequences (`stale`), or reports `0` during active backlog (`false-zero`), naive autoscaling pipelines interpret unavailability or bogus zeroes as zero demand—scaling workers down to `0` while queued jobs continue accumulating in Redis (`O2_BASELINE` failure: `S5_FALSE_ZERO` scaled to `0` workers with `9` unsafe decisions and left `42` unfinished jobs in `R2`).

**Event-Driven Workload** introduces a decoupled reliability layer (`metric-reliability-adapter` + `reliability-core`) paired cleanly with native **KEDA `2.21.0` `spec.fallback`** without modifying KEDA source code.

## 2. Repository Structure & Maven Modules (8 Modules)

| Path | Role / Responsibility |
| --- | --- |
| [`pom.xml`](file:///A:/Event-Driven-Workload/pom.xml) | Parent Maven POM (`1.0.0-SNAPSHOT`, Java `21`, Spring Boot `3.5.6`) managing all 7 child modules |
| [`reliability-core/`](file:///A:/Event-Driven-Workload/reliability-core/pom.xml) | Shared domain models, `MetricFreshnessValidator`, `ScalingPolicyCalculator`, and `ReliabilityStateMachine` |
| [`workload-producer/`](file:///A:/Event-Driven-Workload/workload-producer/pom.xml) | REST producer (`POST /api/jobs`, `/api/jobs/batch`, `GET /api/jobs/stats`, `/health`) enqueueing to Redis `jobs` |
| [`worker-service/`](file:///A:/Event-Driven-Workload/worker-service/pom.xml) | Blocking Redis consumer (`BLPOP jobs`), atomic `SETNX` idempotency, retries (`3`), DLQ (`jobs:dlq`) |
| [`metric-source/`](file:///A:/Event-Driven-Workload/metric-source/pom.xml) | Redis `LLEN jobs` exporter (`/metrics/queue-depth`, `/api/v1/stats`) + fault-injection APIs |
| [`metric-reliability-adapter/`](file:///A:/Event-Driven-Workload/metric-reliability-adapter/pom.xml) | `2s` health/metric poller, validation state machine, audit log, `/api/v1/keda/queue-depth` |
| [`negative-test-campaign/`](file:///A:/Event-Driven-Workload/negative-test-campaign/pom.xml) | Automated JUnit 5 & live Kubernetes `NT-1..NT-5` negative test suite (`KubernetesNegativeCampaignSuiteIT`) |
| [`kpi-evaluation/`](file:///A:/Event-Driven-Workload/kpi-evaluation/pom.xml) | Six-KPI framework (`KPI-1..KPI-6`), percentiles (`p50/p95/p99`), and SHA-256 frozen `KPI2-RUBRIC-v1.0.0` |
| [`kubernetes/`](file:///A:/Event-Driven-Workload/kubernetes/) | Single authoritative Kubernetes & KEDA `2.21.0` manifests (`namespace: event-driven-workload`, 13 YAML files) |
| [`scripts/`](file:///A:/Event-Driven-Workload/scripts/) | PowerShell build, deploy, load, failure, recovery, O3 evaluation, O4 acceptance, and KPI scripts |
| [`docs/`](file:///A:/Event-Driven-Workload/docs/) | Full engineering documentation package & live 5–10 min presentation script ([`DEMO_SCRIPT.md`](file:///A:/Event-Driven-Workload/docs/DEMO_SCRIPT.md)) |
| [`reports/`](file:///A:/Event-Driven-Workload/reports/) | Measured O2, O3, O4, O5 CSV/JSON/Markdown reports, logs, and traceability matrix |

## 3. Quick Start: Build, Deploy & Validate

```powershell
# 1. Verify toolchain & build all 8 Maven modules (offline unit suite)
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o test"

# 2. Build local ':1.0' Docker images & import into desktop-control-plane containerd
.\scripts\build-images.ps1

# 3. Deploy authoritative manifests & verify KEDA 2.21.0
.\scripts\deploy.ps1
.\scripts\verify-keda.ps1

# 4. Run live O4 integration & acceptance suite (AC-1..AC-4)
.\scripts\run-o4-acceptance.ps1
```

## 4. Documentation Index

- **Project Planning & Status:** [`docs/PROJECT_PLAN.md`](file:///A:/Event-Driven-Workload/docs/PROJECT_PLAN.md) | [`docs/DEVELOPMENT_STATUS.md`](file:///A:/Event-Driven-Workload/docs/DEVELOPMENT_STATUS.md)
- **Architecture & Contracts:** [`docs/SYSTEM_ARCHITECTURE.md`](file:///A:/Event-Driven-Workload/docs/SYSTEM_ARCHITECTURE.md) | [`reports/interface-contracts.md`](file:///A:/Event-Driven-Workload/reports/interface-contracts.md) | [`docs/KEDA_PROTOCOL.md`](file:///A:/Event-Driven-Workload/docs/KEDA_PROTOCOL.md) | [`docs/RELIABILITY_STATE_MACHINE.md`](file:///A:/Event-Driven-Workload/docs/RELIABILITY_STATE_MACHINE.md)
- **Operations & Runbooks:** [`docs/OPERATING_GUIDE.md`](file:///A:/Event-Driven-Workload/docs/OPERATING_GUIDE.md) | [`docs/FAILURE_AND_RECOVERY_GUIDE.md`](file:///A:/Event-Driven-Workload/docs/FAILURE_AND_RECOVERY_GUIDE.md) | [`docs/KUBERNETES_DEPLOYMENT.md`](file:///A:/Event-Driven-Workload/docs/KUBERNETES_DEPLOYMENT.md)
- **Experiments, Testing & Evaluation:** [`docs/EXPERIMENTAL_METHODOLOGY.md`](file:///A:/Event-Driven-Workload/docs/EXPERIMENTAL_METHODOLOGY.md) | [`docs/TESTING_GUIDE.md`](file:///A:/Event-Driven-Workload/docs/TESTING_GUIDE.md) | [`docs/KPI_FRAMEWORK.md`](file:///A:/Event-Driven-Workload/docs/KPI_FRAMEWORK.md)
- **Results, Limitations & Presentation:** [`docs/RESULTS_AND_DISCUSSION.md`](file:///A:/Event-Driven-Workload/docs/RESULTS_AND_DISCUSSION.md) | [`docs/LIMITATIONS_AND_FUTURE_WORK.md`](file:///A:/Event-Driven-Workload/docs/LIMITATIONS_AND_FUTURE_WORK.md) | [`docs/DEMO_SCRIPT.md`](file:///A:/Event-Driven-Workload/docs/DEMO_SCRIPT.md)
- **Final Validation Artifacts:** [`reports/o5-validation-report.md`](file:///A:/Event-Driven-Workload/reports/o5-validation-report.md) | [`reports/traceability-matrix.csv`](file:///A:/Event-Driven-Workload/reports/traceability-matrix.csv) | [`reports/independent-review-checklist.md`](file:///A:/Event-Driven-Workload/reports/independent-review-checklist.md)
