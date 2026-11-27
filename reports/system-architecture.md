# System Architecture — Event-Driven Workload

- **Project:** Event-Driven Workload (Reliable Queue-Driven Kubernetes Autoscaling)
- **Validated Cluster:** Docker Desktop (`desktop-control-plane`), Kubernetes `v1.36.1`, KEDA `2.21.0`
- **Namespace:** `event-driven-workload` (workload services), `keda` (KEDA control plane)
- **Authoritative Kubernetes Manifests:** [`kubernetes/`](file:///A:/Event-Driven-Workload/kubernetes/)

---

## 1. End-to-End Architecture Topology

```text
+--------------------+     RPUSH jobs (JSON)      +-----------------------------+
| workload-producer  | -------------------------> |       redis:7-alpine        |
| (ClusterIP :8080)  |                            |      (ClusterIP :6379)      |
+--------------------+                            +--------------+--------------+
                                                                 |
                      +------------------------------------------+------------------------------------------+
                      | BLPOP jobs / SETNX idempotency                                                      | LLEN jobs
                      v                                                                                     v
+----------------------------------------+                                                +--------------------------------+
|            worker-service              |                                                |         metric-source          |
| (Deployment/worker-deployment, [1..10])|                                                |       (ClusterIP :8080)        |
+----------------------------------------+                                                +---------------+----------------+
                      ^                                                                                   |
                      | Scales pods [1..10]                                                               | Polls /health & /metrics/queue-depth (2s)
                      |                                                                                   v
+----------------------------------------+     Scrapes 5s /metrics      +--------------------------------------------------------+
|  Kubernetes HPA                        | <--------------------------  |              metric-reliability-adapter                |
|  (keda-hpa-worker-scaledobject)        |  + KEDA 2.21.0 metrics-api   |  (ReliabilityStateMachine + ScalingPolicyCalculator)     |
+----------------------------------------+  + Fallback(3 -> 2 pods)     +--------------------------------------------------------+
```

## 2. Core Components & Maven Modules

1. [`reliability-core`](file:///A:/Event-Driven-Workload/reliability-core/pom.xml): Shared domain records (`WorkloadJob`, `MetricSample`, `ReliabilityState`, `OperationalMode`, `FailureReason`), `MetricFreshnessValidator`, `ScalingPolicyCalculator`, and `ReliabilityStateMachine` (`NORMAL`, `DEGRADED`, `RECOVERING` / internal `HEALTHY`, `DEGRADED_STALE`, `SAFE_DEGRADED`, `RECOVERING`).
2. [`workload-producer`](file:///A:/Event-Driven-Workload/workload-producer/pom.xml): Spring Boot producer exposing `POST /api/jobs` and `POST /api/jobs/batch`, pushing UUID-keyed jobs into Redis list `jobs`.
3. [`worker-service`](file:///A:/Event-Driven-Workload/worker-service/pom.xml): Spring Boot concurrent consumer (`WORKER_CONCURRENCY=2`, `BLPOP` timeout `2s`) with two-stage Redis idempotency (`jobs:processed:inflight:<jobId>` + `jobs:processed:<jobId>` TTL `3600s`), bounded retries (`MAX_RETRIES=3`), and DLQ routing (`jobs:dlq`). Decoupled from metric-source outages so job draining continues during telemetry blindness.
4. [`metric-source`](file:///A:/Event-Driven-Workload/metric-source/pom.xml): Spring Boot telemetry exporter reading Redis `LLEN jobs` with monotonic sequence numbers, freshness timestamps, and fault-injection controls (HTTP 503, artificial latency, malformed JSON, stale timestamps, false-zero).
5. [`metric-reliability-adapter`](file:///A:/Event-Driven-Workload/metric-reliability-adapter/pom.xml): Spring Boot reliability control plane polling `metric-source` every `2000ms` (`1500ms` HTTP timeout), validating freshness and false-zero drops, recording every state transition (`auditHistory`), and serving `/api/v1/keda/queue-depth` (HTTP `200` with `effectiveQueueDepth` when healthy/absorbing or HTTP `503` in `SAFE_DEGRADED` to trigger KEDA fallback).
6. [`negative-test-campaign`](file:///A:/Event-Driven-Workload/negative-test-campaign/pom.xml) & [`kpi-evaluation`](file:///A:/Event-Driven-Workload/kpi-evaluation/pom.xml): Automated negative tests (`NT-1`..`NT-5`), KPI evaluator (`KPI-1`..`KPI-6`), and frozen KPI-2 rubric framework.

## 3. Configuration & Safety Controls ([`configmap.yaml`](file:///A:/Event-Driven-Workload/kubernetes/configmap.yaml) & [`worker-scaledobject.yaml`](file:///A:/Event-Driven-Workload/kubernetes/worker-scaledobject.yaml))

| Safety Control / Parameter | Value | Enforcing Layer | Safety Purpose |
| --- | --- | --- | --- |
| `POLL_INTERVAL_MS` / `REQUEST_TIMEOUT_MS` | `2000 ms` / `1500 ms` | Reliability Adapter | Fast bounded failure detection (< KEDA `2s` scrape timeout) |
| `FAILURE_THRESHOLD` | `2` polls (`~3.1–4.1s`) | Reliability Adapter | Absorbs single-poll jitter in `DEGRADED_STALE`, then triggers `SAFE_DEGRADED` |
| `PROPAGATE_OUTAGE_AS_HTTP503` | `true` | Reliability Adapter | Never masks an unavailable metric as `0`; signals KEDA fallback cleanly |
| `STALE_AGE_THRESHOLD_MILLIS` | `10000 ms` | Reliability Adapter | Rejects frozen sequence numbers or expired timestamps |
| `FALSE_ZERO_DROP_THRESHOLD` / `CONFIRMATION_POLLS` | `5` / `15` polls (~`30s`) | Reliability Adapter | Guards against sudden `>=5 -> 0` false-zero drops (`FALSE_ZERO_ANOMALY`) |
| `SAFE_FLOOR_QUEUE_DEPTH` | `10` | Reliability Adapter | Accumulation-aware depth floor (`max(lastHealthyQueueDepth, 10)`) during `DEGRADED_STALE` |
| `RECOVERY_SUCCESS_THRESHOLD` | `2` healthy polls | Reliability Adapter | Requires consecutive healthy polls (`DEGRADED -> RECOVERING -> NORMAL`) before clearing |
| `minReplicaCount` / `maxReplicaCount` | `1` / `10` | KEDA + HPA | Prevents worker scale-to-zero and caps cluster burst resource usage |
| `fallback.failureThreshold` / `replicas` / `behavior` | `3` / `2` / `currentReplicasIfHigher` | KEDA 2.21.0 | Holds `>= max(2, currentReplicas)` workers on persistent upstream `503` |
| `IDEMPOTENCY_TTL_SECONDS` / `MAX_RETRIES` | `3600s` / `3` | Worker Service | Prevents duplicate job completion and bounds failure retries into `jobs:dlq` |
| Kubernetes Probes (`startup`, `readiness`, `liveness`) | HTTP `:8080/actuator/health/*` | Kubernetes Kubelet | `management.health.redis.enabled=false` keeps pods Ready/Alive to drain or reconnect cleanly |
