# Experimental Methodology — Event-Driven Workload

This document defines the controlled experimental design used across **O2 Baseline**, **O3 Candidate**, **Ablation**, **Sensitivity**, and **O4 Acceptance** evaluations.

---

## 1. Shared Environment & Control Variables

All comparative experiments run on the same cluster with identical compute limits and workload generators:
- **Cluster / Namespace:** `docker-desktop` (`desktop-control-plane`, Kubernetes `v1.36.1`, KEDA `2.21.0`) / `event-driven-workload`
- **Container Images:** `redis:7-alpine`, `workload-producer:1.0`, `worker-service:1.0`, `metric-source:1.0`, `metric-reliability-adapter:1.0`
- **Worker Envelope:** CPU `100m/500m`, Memory `256Mi/512Mi`, `WORKER_CONCURRENCY=2`, `PROCESSING_DELAY_MS=800`, `JOB_TIMEOUT_MS=5000`, `MAX_RETRIES=3`, `targetValue=10`, `maxReplicaCount=10`, `pollingInterval=5s`, `cooldownPeriod=30s`
- **CPU / Memory Measurement:** Direct containerd `docker exec desktop-control-plane crictl stats` (Docker Desktop omits `metrics-server`).
- **Isolation Between Trials:** Every trial resets faults (`POST /api/fault/reset`), clears Redis (`FLUSHDB`), waits for baseline steady state, and verifies unique completion counts via Redis `jobs:processed:*` and `jobs:dlq`.

## 2. Normal Workload Sweep (`D1`–`D5`)

Script: [`scripts/run-normal-scaling-experiment.ps1`](file:///A:/Event-Driven-Workload/scripts/run-normal-scaling-experiment.ps1)
- Conditions: `D1=0`, `D2=10`, `D3=30`, `D4=70`, `D5=100` jobs (`jobType=normal-D*`, `sleepMs=2500`).
- Recorded metrics: timestamps (`SubmittedAt`, `FirstScaleUpAt`, `CompletedAt`), Redis depth, `metric-source` depth, adapter mode/desired, KEDA `Ready`/`Active`/`Fallback`, HPA current/desired, worker spec/ready replicas, unique completions, CPU %, and memory MB.

## 3. Baseline vs. Candidate Comparison (`O2_BASELINE` vs. `O3_CANDIDATE`)

Script: [`scripts/run-o3-evaluation.ps1`](file:///A:/Event-Driven-Workload/scripts/run-o3-evaluation.ps1) (`-Suite baseline-vs-candidate -FaultWindowSeconds 36`)
- **Workload Dataset:** `70` jobs per trial (`sleepMs=2800`), `N=2` repeated trials per fault scenario (`20` total paired runs).
- **Configurations:**
  - `O2_BASELINE`: Direct KEDA `metrics-api` -> `metric-source` (`valueLocation=queueDepth`), `minReplicaCount=0`, no adapter, no KEDA `fallback`.
  - `O3_CANDIDATE`: `metric-reliability-adapter` (`FAILURE_THRESHOLD=2`, `POLL_INTERVAL_MS=2000`, `STALE_AGE_THRESHOLD_MILLIS=10000`, `FALSE_ZERO_DROP_THRESHOLD=5`, `FALSE_ZERO_CONFIRMATION_POLLS=15`) + KEDA `fallback` (`failureThreshold=3`, `replicas=2`, `currentReplicasIfHigher`, `minReplicaCount=1`).
- **Five Fault Scenarios (`S1`–`S5`, matching Prompt 10 `F1`–`F5`):**
  - `S1_503` / `F1`: `POST /api/fault/enable` (HTTP `503`)
  - `S2_TIMEOUT` / `F2`: `POST /failure/latency` (`3500ms > 1500ms`)
  - `S3_MALFORMED` / `F3`: `POST /failure/malformed/enable` (truncated JSON)
  - `S4_STALE` / `F4`: `POST /failure/stale/enable` (`60s > 10s`)
  - `S5_FALSE_ZERO` / `F5`: `POST /failure/false-zero/enable` (`queueDepth=0` while Redis has jobs)
- **12 Measurements Collected per Trial:** Detection latency, fallback activation latency, min/max worker replicas, fault queue retention/accumulation, job throughput, total completion time, post-reset recovery time, failed/lost jobs, CPU mean/peak %, memory mean/peak MB, and count of unsafe scaling decisions.

## 4. Ablation & Sensitivity Design

- **Ablation (`ABL-0..ABL-3` across `S1_503` and `S5_FALSE_ZERO`, `8` runs):**
  - `ABL-0`: No adapter, no KEDA fallback (`min=0`)
  - `ABL-1`: Native KEDA fallback only (`min=1`, direct `metric-source`)
  - `ABL-2`: Reliability adapter only (`min=0`, no KEDA fallback)
  - `ABL-3`: Full O3 contribution (adapter + KEDA fallback + `min=1`)
- **Sensitivity (`6` runs under `S1_503`):**
  - Queue Depth sweep: `20`, `60`, `100` jobs (`FT=2 / Keda=3`)
  - Consecutive Failure Threshold sweep: `(1 / 1)`, `(2 / 3)`, `(4 / 5)` at `60` queued jobs (updating ConfigMap `FAILURE_THRESHOLD` + `worker-scaledobject` `fallback.failureThreshold`, always restored in `finally`).
