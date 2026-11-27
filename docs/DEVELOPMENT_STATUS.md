# Event-Driven Workload — Development Status

- **Last Updated (UTC):** `2026-11-27T07:04:00Z`
- **Cluster Context:** Docker Desktop (`desktop-control-plane`), Kubernetes `v1.36.1`, KEDA `2.21.0` (`keda` namespace untouched)
- **Authoritative Manifests:** [`kubernetes/`](file:///A:/Event-Driven-Workload/kubernetes/) (`13` YAML files in namespace `event-driven-workload`)
- **Current O5 Gate Verdict:** **`HELD — REQUIRES REVISION`** (see [`reports/o5-validation-report.md`](file:///A:/Event-Driven-Workload/reports/o5-validation-report.md))

---

## 1. Completed Milestones

- [x] **Multi-Module Maven Implementation (`8` Modules):** Root parent POM + `reliability-core`, `workload-producer`, `worker-service`, `metric-source`, `metric-reliability-adapter`, `negative-test-campaign`, and `kpi-evaluation` compile cleanly (`mvn -o test`: `51` unit tests pass, `0` failed, `0` skipped).
- [x] **Docker Desktop Kubernetes Deployment:** Local `:1.0` container images built and imported into `desktop-control-plane` containerd (`k8s.io`), all `5` workload deployments (`redis`, `workload-producer`, `worker-deployment`, `metric-source`, `metric-reliability-adapter`) `1/1 Ready`, `ScaledObject/worker-scaledobject` `READY=True`, `HPA/keda-hpa-worker-scaledobject` `1..10` active.
- [x] **O2 Baseline & Operational Experiments:**
  - Normal workload scaling (`D1..D5`: `0, 10, 30, 70, 100` jobs -> `1..9` replicas, `210/210` unique completions, `0` DLQ).
  - Controlled fault injection (`F1..F5`): `F1..F4` passed; `F5` exposed `30s` confirmation-window false-zero violation.
  - Recovery verification (`R1..R3`): `75/75` unique completions across HTTP 503, Timeout, Malformed JSON (`0` duplicates, `0` DLQ).
  - Mandatory negative campaign (`NT-1..NT-5`): `5/5 PASS`.
- [x] **O3 Comparative Evaluation:** `34` live cluster runs completed (`20` `O2_BASELINE` vs `O3_CANDIDATE`, `8` ablation `ABL-0..ABL-3`, `6` sensitivity `QD` & `FT`).
- [x] **O4 System Integration & Acceptance Validation:** All `15` end-to-end checks verified; `AC-1..AC-4` `4/4 PASS` with live logs & `53` Actuator metrics per Spring service.
- [x] **O5 Validation, Traceability & Documentation Package:** `o5-validation-report.md`, `traceability-matrix.csv`, `independent-review-checklist.md`, and complete `docs/` suite published.

## 2. Open Defects, Limitations & Revision Items

1. **CRITICAL — Extended False-Zero Confirmation Expiration (`F5` / `S5_FALSE_ZERO > 30s`):**
   - `MetricFreshnessValidator` clears `FALSE_ZERO_ANOMALY` after `FALSE_ZERO_CONFIRMATION_POLLS=15` (`~30s`) without checking Redis or worker pending job state. Revising this check is required before lifting the `HELD` status (`KPI-1 = FAIL`).
2. **Incomplete Statistical KPI Benchmark Runs (`KPI-2..KPI-6`):**
   - `>= 30` non-warmup HTTP latency/error trials per condition (`KPI-3`, `KPI-5`, `KPI-6`) and `>= 3` stochastic repeats per condition in the `reports/kpi/` ledger (`KPI-4`) have not yet been executed/populated (`INSUFFICIENT_EVIDENCE`).
3. **Unreviewed Checklist:** [`reports/independent-review-checklist.md`](file:///A:/Event-Driven-Workload/reports/independent-review-checklist.md) and dual-rater `KPI-2` sheets (`KPI2-RUBRIC-v1.0.0`) await external supervisor review.

## 3. Environment Quirks Observed During Development

- `JAVA_HOME=C:\Program Files\Java\jdk-21` must be set explicitly in PowerShell sessions before invoking `C:\apache-maven-3.9.16\bin\mvn.cmd`.
- Docker Desktop lacks Kubernetes `metrics-server`; worker container CPU/memory telemetry is collected directly via `docker exec desktop-control-plane crictl stats`.
- Port-forwarding (`18081..18084`) is needed for host-side automation scripts (`scripts/*.ps1`) reaching ClusterIP services.
