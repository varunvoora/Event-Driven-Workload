# System Interface Contracts — Event-Driven Workload

- **Version:** `1.0.0-SNAPSHOT`
- **Authoritative Manifests:** [`kubernetes/`](file:///A:/Event-Driven-Workload/kubernetes/)
- **Namespace:** `event-driven-workload`
- **Shared ConfigMap:** `event-driven-workload-config`

---

## 1. End-to-End Architecture & Data Flows

```text
Producer (workload-producer:8080)
   └─ RPUSH jobs (JSON WorkloadJob) ───────────────► Redis (redis:6379)
                                                        │
        ┌───────────────────────────────────────────────┴───────────────────────────────┐
        ▼                                                                               ▼
Worker (worker-service:8080 / Deployment worker-deployment)                  Metric Source (metric-source:8080)
  - BLPOP jobs (timeout=2s)                                                    - LLEN jobs
  - SETNX jobs:processed:inflight:<id>                                         - GET /metrics/queue-depth
  - SETNX jobs:processed:<id>                                                  - Fault controls (/failure/*, /api/fault/*)
  - Retry -> RPUSH jobs / Exhausted -> RPUSH jobs:dlq                                   │
        ▲                                                                               ▼
        │                                                       Reliability Adapter (metric-reliability-adapter:8080)
        │                                                         - Polls /health & /metrics/queue-depth every 2000ms
        │                                                         - State Machine: NORMAL / DEGRADED / RECOVERING
        │                                                         - GET /api/v1/keda/queue-depth (200 or 503)
        │                                                                               │
        └───────── Scales replicas [1..10] ◄── HPA (keda-hpa-worker-scaledobject) ◄──── KEDA 2.21.0 (metrics-api, 5s poll)
```

---

## 2. Service-to-Service Contracts

### Contract A: `workload-producer` → `redis`
- **Service DNS:** `redis.event-driven-workload.svc.cluster.local:6379` (short host `redis`)
- **Env Config (`event-driven-workload-config`):** `REDIS_HOST=redis`, `REDIS_PORT=6379`, `REDIS_QUEUE_KEY=jobs`, `MAX_BATCH_SIZE=1000`
- **API & Queue Format:**
  - `POST /api/jobs` / `POST /jobs`: enqueues single `WorkloadJob` JSON (`jobId` UUID, `createdAt`, `payload`, `attempt=1`) via Redis `RPUSH jobs`. Returns `201 Created`; returns `503 Service Unavailable` when Redis is unreachable.
  - `POST /api/jobs/batch` / `POST /jobs/bulk`: batch enqueues up to `1000` jobs returning `{ jobsCreated, jobIds, queueKey, queueDepth, submittedAt }`.
  - `GET /api/jobs/stats` / `GET /jobs/stats`: returns `{ service, queueKey, totalJobsSubmitted, currentQueueDepth, redisStatus, timestamp }`.
  - `GET /health` & Actuator `/actuator/health/{readiness,liveness}`: port `8080`.

### Contract B: `redis` ↔ `worker-service` (`Deployment/worker-deployment`)
- **Service DNS:** `worker-service.event-driven-workload.svc.cluster.local:8080`
- **Env Config (`event-driven-workload-config`):**
  - `REDIS_HOST=redis`, `REDIS_PORT=6379`, `REDIS_QUEUE_KEY=jobs`
  - `REDIS_DLQ_KEY=jobs:dlq`, `PROCESSED_KEY_PREFIX=jobs:processed:`, `IDEMPOTENCY_TTL_SECONDS=3600`
  - `WORKER_CONCURRENCY=2`, `POLL_TIMEOUT_SECONDS=2`, `PROCESSING_DELAY_MS=800`, `JOB_TIMEOUT_MS=5000`, `MAX_RETRIES=3`, `WORKER_AUTO_START=true`
- **Processing & Reliability Semantics:**
  - Consumes asynchronously from `jobs` via `BLPOP`; keeps consuming during `metric-source` or `metric-reliability-adapter` outages.
  - Prevents duplicate execution across concurrent threads and pods using atomic in-flight claim (`jobs:processed:inflight:<jobId>`) + completion `SETNX` (`jobs:processed:<jobId>`).
  - Releases in-flight claim before retrying (`attempt + 1 <= maxRetries`); moves exhausted/timed-out jobs to `jobs:dlq`.
  - `management.health.redis.enabled=false` keeps liveness/readiness responsive while reconnect backoff (`1s..10s`) recovers from Redis outages; `terminationGracePeriodSeconds: 30` allows clean shutdown.
  - Endpoints: `GET /api/worker/stats`, `GET /health`, `/actuator/health/{readiness,liveness}`.

### Contract C: `redis` → `metric-source`
- **Service DNS:** `metric-source.event-driven-workload.svc.cluster.local:8080`
- **Env Config (`event-driven-workload-config`):** `REDIS_HOST=redis`, `REDIS_PORT=6379`, `REDIS_QUEUE_KEY=jobs`
- **Telemetry & Fault Injection Endpoints:**
  - `GET /metrics/queue-depth` & `GET /api/v1/stats`: returns `MetricSample` JSON `{ queueDepth, timestamp, status, sequenceNumber, simulatedStale, simulatedFalseZero }`.
  - **Outage Rule:** Returns HTTP `503 Service Unavailable` when fault mode is enabled OR Redis is unavailable — **never** returns `0` as a substitute for unavailable telemetry.
  - `GET /health`: returns `200 UP` or `503 DEGRADED` (`management.health.redis.enabled=false` preserves Actuator HTTP probes for Kubernetes while application `/health` reflects Redis & fault state).
  - Fault Controls: `POST /api/fault/enable`, `POST /api/fault/disable`, `GET /api/fault/status`, `POST /failure/latency`, `POST /failure/stale/enable`, `POST /failure/false-zero/enable`, `POST /api/fault/reset`.

### Contract D: `metric-source` → `metric-reliability-adapter`
- **Service DNS:** `metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080`
- **Env Config (`event-driven-workload-config`):**
  - `METRIC_SOURCE_URL=http://metric-source.event-driven-workload.svc.cluster.local:8080/metrics/queue-depth`
  - `METRIC_SOURCE_HEALTH_URL=http://metric-source.event-driven-workload.svc.cluster.local:8080/health`
  - `POLL_INTERVAL_MS=2000`, `REQUEST_TIMEOUT_MS=1500`, `SCHEDULING_ENABLED=true`, `PROPAGATE_OUTAGE_AS_HTTP503=true`
  - `MIN_REPLICAS=1`, `MAX_REPLICAS=10`, `TARGET_QUEUE_PER_REPLICA=10`, `FAILURE_THRESHOLD=2`
  - `STALE_AGE_THRESHOLD_MILLIS=10000`, `FALSE_ZERO_DROP_THRESHOLD=5`, `FALSE_ZERO_CONFIRMATION_POLLS=15`, `RECOVERY_SUCCESS_THRESHOLD=2`, `SAFE_FLOOR_QUEUE_DEPTH=10`
- **Controller Endpoints:**
  - `GET /api/reliability/status` (and `GET /status`): `{ mode (NORMAL|DEGRADED|RECOVERING), state, metricSourceHealthy, observedReplicas, desiredReplicas, reconciled, reconciliationAction, effectiveQueueDepth, ... }`
  - `GET /api/reliability/transitions` (and `GET /audit`): full recorded state-transition log
  - `POST /api/reliability/reconcile`: idempotent reconciliation accepting `Idempotency-Key` header and `observedReplicas` parameter
  - `GET /health`, `/actuator/health/{readiness,liveness}`

### Contract E: `metric-reliability-adapter` → `KEDA 2.21.0` → `Deployment/worker-deployment`
- **KEDA Resource:** `ScaledObject/worker-scaledobject` (`apiVersion: keda.sh/v1alpha1`) in namespace `event-driven-workload`
- **Target:** `apps/v1.Deployment` `worker-deployment`
- **Trigger (`metrics-api`):**
  - `url`: `http://metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080/api/v1/keda/queue-depth`
  - `format`: `json`, `valueLocation`: `effectiveQueueDepth`, `targetValue`: `"10"`, `activationTargetValue`: `"0"`, `timeout`: `"2s"`
- **Scaling & Fallback Policy:**
  - Bounds: `minReplicaCount: 1`, `maxReplicaCount: 10`, `pollingInterval: 5`, `cooldownPeriod: 30`
  - HPA (`keda-hpa-worker-scaledobject`): `AverageValue = 10`, `scaleDown.stabilizationWindowSeconds: 15`, max 1 pod scale-down per 10s
  - Native KEDA Fallback: `failureThreshold: 3`, `replicas: 2`, `behavior: currentReplicasIfHigher`
  - Behavior across modes:
    - `NORMAL` (`HEALTHY`): HTTP `200` with actual `effectiveQueueDepth` -> linear scaling `[1..10]`
    - `DEGRADED_STALE` (failure count 1, or stale/false-zero anomaly): HTTP `200` with `effectiveQueueDepth = max(lastHealthyQueueDepth, 10)` (never `0`)
    - `SAFE_DEGRADED` (`>= 2` upstream failures): HTTP `503` to KEDA -> activates KEDA `Fallback=True` (`max(2, currentReplicas)`)
    - `RECOVERING`: HTTP `200` with accumulated live queue depth -> drains backlog cleanly and returns to `NORMAL` after 2 healthy polls
