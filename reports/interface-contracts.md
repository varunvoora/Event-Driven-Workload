# Verified Interface Contracts — Event-Driven Workload

- **Environment:** Namespace `event-driven-workload`, Docker Desktop Kubernetes `v1.36.1`, KEDA `2.21.0`
- **Live Verification Evidence:** [`o4-telemetry-snapshot.json`](file:///A:/Event-Driven-Workload/reports/o4-telemetry-snapshot.json) & [`o4-acceptance-execution.log`](file:///A:/Event-Driven-Workload/reports/o4-acceptance-execution.log) (`2026-11-27T06:54:48Z`–`06:57:48Z`)

---

## 1. Service Discovery & Endpoint Bindings (`kubectl get endpoints`)

| Service | ClusterIP & Port | Backing Pod Endpoint(s) | Purpose |
| --- | --- | --- | --- |
| `redis` | `10.96.240.234:6379` | `10.244.0.6:6379` | Durable Redis list queue (`jobs`), DLQ (`jobs:dlq`), idempotency keys (`jobs:processed:*`) |
| `workload-producer` | `10.96.185.50:8080` | `10.244.0.10:8080` | Job ingestion REST API (`RPUSH jobs`) |
| `worker-service` | `10.96.244.117:8080` | `10.244.0.8:8080` (scales `1..10`) | Background `BLPOP jobs` workers + status telemetry |
| `metric-source` | `10.96.243.78:8080` | `10.244.0.7:8080` | Queue-depth exporter (`LLEN jobs`) & fault-injection endpoints |
| `metric-reliability-adapter` | `10.96.147.176:8080` | `10.244.0.11:8080` | Metric validation, state machine, KEDA external `metrics-api` provider |

---

## 2. Verified Service-to-Service Contracts

### Contract 1: Client -> `workload-producer` -> `redis`
- **Ingest Single Job:** `POST /api/jobs` (JSON `jobType`, `payload`) -> HTTP `201`, pushes JSON `WorkloadJob` (`jobId`, `createdAt`, `attempt=1`) via `RPUSH jobs`.
  - *Observed O4 probe:* `POST /api/jobs` (`o4-smoke`) created `jobId=491ea64b-1529-42bc-b498-05cd37fb4600` on `queueKey=jobs`.
- **Ingest Batch:** `POST /api/jobs/batch` (`count <= 1000`, `jobType`, `payload`) -> HTTP `201` `{ jobsCreated, jobIds, queueKey, queueDepth, submittedAt }`.
  - *Observed O4 probes:* `AC-1` created `45` jobs (`queueDepth=45`); `AC-2/3/4` created `65` jobs.
- **Health & Stats:** `GET /health` (`status=UP`, `redisStatus=UP`), `GET /api/jobs/stats`, `GET /actuator/metrics` (`53` metrics).

### Contract 2: `redis` <-> `worker-service` (`Deployment/worker-deployment`)
- **Queue Consumption:** `BLPOP jobs` (timeout `2s`, concurrency `2`, `PROCESSING_DELAY_MS=800` + optional job `sleepMs`, `JOB_TIMEOUT_MS=5000`).
- **Idempotency & Retries:** Atomic `SETNX jobs:processed:inflight:<jobId>` before execution; atomic `SETNX jobs:processed:<jobId>` (`TTL=3600s`) upon completion; retry up to `MAX_RETRIES=3`; exhausted jobs pushed to `jobs:dlq`.
- **Resilience:** `worker-service` connects solely to Redis and keeps processing during `metric-source` and adapter failures.
  - *Observed O4 evidence:* `workerStats` reported `running=true, redisConnected=true, maxRetries=3, duplicatesSkipped=0`; during `AC-3` HTTP 503 outage, queue drained continuously from `55` -> `31` jobs; `AC-1` (`45/45`) and `AC-4` (`65/65`) finished with `dlq=0`.

### Contract 3: `redis` -> `metric-source` -> `metric-reliability-adapter`
- **Metric Export:** `GET /metrics/queue-depth` and `GET /api/v1/stats` -> JSON `{ queueDepth, timestamp, status, sequenceNumber, simulatedStale, simulatedFalseZero }`.
  - *Outage behavior:* Returns HTTP `503` when `/api/fault/enable` is active or Redis is unreachable. Never converts unavailability into `0`.
- **Fault Injection Control API (for controlled testing):** `POST /api/fault/enable`, `POST /api/fault/reset`, `POST /failure/latency`, `POST /failure/stale/enable`, `POST /failure/false-zero/enable`, `POST /failure/malformed/enable`, `GET /health` (`200 UP` or `503 DEGRADED`).
- **Adapter Reliability API:**
  - `GET /api/reliability/status`: Exposes `mode` (`NORMAL|DEGRADED|RECOVERING`), `state` (`HEALTHY|DEGRADED_STALE|SAFE_DEGRADED|RECOVERING`), `failureReason`, `effectiveQueueDepth`, `desiredReplicas`, `observedReplicas`, `reconciled`.
  - `GET /api/reliability/transitions`: Full immutable audit trail of state transitions (`NORMAL->DEGRADED_STALE->SAFE_DEGRADED->RECOVERING->NORMAL`).
  - `POST /api/reliability/reconcile`: Idempotent reconciliation endpoint honoring `Idempotency-Key`.

### Contract 4: `metric-reliability-adapter` -> `KEDA 2.21.0` -> `HPA` -> `Deployment/worker-deployment`
- **KEDA Scraper Target (`worker-scaledobject`):**
  - `GET http://metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080/api/v1/keda/queue-depth`
  - JSON field `valueLocation: effectiveQueueDepth`, `targetValue: "10"`, `pollingInterval: 5`, `timeout: "2s"`.
- **Contract Semantics:**
  - Normal operation: HTTP `200`, `effectiveQueueDepth = LLEN(jobs)` -> HPA scales `worker-deployment` within `[1..10]`.
  - Transient 1st failure / stale (`DEGRADED_STALE`): HTTP `200`, `effectiveQueueDepth = max(lastHealthyQueueDepth, 10)` -> prevents false scale-to-zero.
  - Persistent upstream outage (`>= 2` failures, `SAFE_DEGRADED`): HTTP `503` -> after `3` consecutive KEDA scrapes, KEDA activates `Fallback=True` (`replicas: 2`, `behavior: currentReplicasIfHigher`).
  - Restoration (`>= 2` healthy polls): Returns HTTP `200` with live queue depth, KEDA flips `Fallback=False`, HPA resumes normal metric scaling (`ValidMetricFound`).
