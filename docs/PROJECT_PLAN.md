# Event-Driven Workload — Project Plan

## 1. Objective & Research Motivation

Kubernetes event-driven autoscalers depend on external metric exporters to scale stateless workers dynamically between idle and peak demand. In production clusters, metric pipelines can suffer partial failures (`HTTP 503`, upstream stalls/timeouts, truncated JSON payloads, frozen caches/stale timestamps, or erroneous zero readings while work remains queued). Traditional HPA/KEDA configurations without metric validation lack semantic health detection and can either hold unverified state or scale workers down to zero during real demand.

The objective of **Event-Driven Workload** is to design, implement, evaluate, and validate a non-intrusive reliability adapter and fallback architecture on **Docker Desktop Kubernetes (`v1.36.1`)** and **KEDA `2.21.0`** without modifying KEDA source code.

## 2. Phased Work Breakdown (`O1`–`O5`)

| Phase | Scope & Deliverable Focus | Key Artifacts | Current Status |
|---|---|---|---|
| **O1: Core Architecture & Services** | Multi-module Maven architecture (`reliability-core`, `workload-producer`, `worker-service`, `metric-source`, `metric-reliability-adapter`), idempotent Redis job lifecycle, Dockerfiles, authoritative `kubernetes/` manifests, KEDA `2.21.0` `ScaledObject` | `pom.xml`, `kubernetes/*.yaml`, `docs/RELIABILITY_STATE_MACHINE.md` | **COMPLETE** |
| **O2: Baseline Behaviour & Failure Discovery** | Normal queue sweep (`D1..D5`), controlled fault injection (`F1..F5`), recovery checks (`R1..R3`), mandatory negative campaign (`NT-1..NT-5`), KPI measurement module (`kpi-evaluation`) & frozen KPI-2 rubric | `normal-scaling-*`, `metric-failure-*`, `recovery-*`, `negative-test-*`, `reports/kpi/` | **COMPLETE (Exposed `F5` false-zero ceiling)** |
| **O3: Candidate Experimental Evaluation** | Controlled head-to-head comparison (`O2_BASELINE` vs. `O3_CANDIDATE` across `S1..S5`), component ablation (`ABL-0..ABL-3`), sensitivity (`QD=20/60/100`, `FT=1/2/4`) | `baseline-vs-candidate.csv`, `ablation-results.csv`, `sensitivity-results.csv`, `o3-experimental-analysis.md` | **COMPLETE (`34` live runs)** |
| **O4: Integration & Acceptance Validation** | Live end-to-end verification across data & control planes (`15` checks), live logs/Actuator telemetry, and acceptance tests `AC-1..AC-4` | `acceptance-test-results.csv`, `o4-system-integration-report.md`, `system-architecture.md`, `interface-contracts.md` | **COMPLETE (`4/4` PASS)** |
| **O5: Validation, Traceability & Docs** | Target/guardrail audit, traceability matrix (`23` rows), independent review checklist (un-signed), final documentation & presentation script | `o5-validation-report.md`, `traceability-matrix.csv`, `independent-review-checklist.md`, `docs/*.md` | **COMPLETE (`HELD — REQUIRES REVISION` due to `F5` / `KPI-2..6`)** |

## 3. Target Architecture & Module Responsibilities

1. **`reliability-core`**: Defines immutable domain records (`WorkloadJob`, `MetricSample`, `ReliabilityDecision`, `AuditEvent`), `MetricFreshnessValidator`, `ScalingPolicyCalculator`, and thread-safe `ReliabilityStateMachine`.
2. **`workload-producer`**: Exposes single (`POST /api/jobs`) and batch (`POST /api/jobs/batch`, up to `1000` jobs) ingestion endpoints backed by Redis `RPUSH jobs`.
3. **`worker-service`**: Consumes `jobs` via `BLPOP` (`WORKER_CONCURRENCY=2`), enforces distributed idempotency (`jobs:processed:inflight:*` + `jobs:processed:*`), handles retries (`MAX_RETRIES=3`), and isolates failures in `jobs:dlq`.
4. **`metric-source`**: Reads live Redis `LLEN jobs` with sequence numbers and timestamps; exposes controlled fault-injection endpoints (`503`, `latency`, `stale`, `malformed`, `false-zero`).
5. **`metric-reliability-adapter`**: Polls `metric-source` every `2000ms` (`1500ms` timeout), applies `ReliabilityStateMachine` rules (`FAILURE_THRESHOLD=2`, `STALE_AGE_THRESHOLD_MILLIS=10000`, `FALSE_ZERO_DROP_THRESHOLD=5`), exposes `/api/v1/keda/queue-depth`, and records transitions via `/api/reliability/transitions`.
6. **`negative-test-campaign`**: Executes standalone JUnit 5 and Kubernetes `KubernetesNegativeCampaignSuiteIT` (`NT-1..NT-5`).
7. **`kpi-evaluation`**: Computes `p50`/`p95`/`p99`, service error %, recovery %, SHA-256 frozen `KPI2-RUBRIC-v1.0.0`, and strict sample-size / missing-value honesty checks.

## 4. Acceptance & Guardrail Exit Criteria

- All `AC-1..AC-4` acceptance criteria pass cleanly on the live cluster.
- All `NT-1..NT-5` negative test cases pass with `0` lost or duplicated jobs and `minWorkerReplicas >= 1`.
- Zero safety violations across all fault modes (including prolonged `>30s` `F5` false-zero injection — **currently OPEN revision item**).
- Statistical `>= 3` stochastic and `>= 30` non-warmup latency/error KPI datasets plus 2-rater `KPI-2` sign-off — **currently PENDING approval/execution**.
