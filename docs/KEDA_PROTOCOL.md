# KEDA 2.21.0 Integration & Metric Protocol

## 1. Selected Scaler: `metrics-api` (HTTP JSON) + Native `spec.fallback`

The `worker-scaledobject` resource uses KEDA `2.21.0`'s built-in `metrics-api` trigger polling `metric-reliability-adapter`:

- **Endpoint:** `GET http://metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080/api/v1/keda/queue-depth`
- **Format:** `json`
- **Value Path (`valueLocation`):** `effectiveQueueDepth`
- **Target Value (`targetValue`):** `10` (`AverageValue` metric type; `ceil(effectiveQueueDepth / 10)` replicas)
- **Replica Bounds:** `minReplicaCount: 1`, `maxReplicaCount: 10`
- **Polling & Cooldown:** `pollingInterval: 5`, `cooldownPeriod: 30`, HPA `scaleDown.stabilizationWindowSeconds: 15`
- **Native Fallback (`spec.fallback`):** `failureThreshold: 3`, `replicas: 2`, `behavior: currentReplicasIfHigher`

## 2. Response Protocol & Reliability States

| Reliability State | Upstream `metric-source` Condition | Adapter `/api/v1/keda/queue-depth` Response | KEDA / HPA Behavior |
|---|---|---|---|
| `HEALTHY` | HTTP 200, fresh timestamp, consistent depth | `200 OK`, `effectiveQueueDepth = <actual>` | Normal queue-depth scaling `[1..10]` |
| `DEGRADED_STALE` | 1st error / timeout / stale / false-zero | `200 OK`, `effectiveQueueDepth = max(lastHealthy, 10)` | Holds safe non-zero depth; prevents zero-collapse |
| `SAFE_DEGRADED` | `>= 2` consecutive errors / anomalies | `503 Service Unavailable` (with `protectedFloorDepth`) | Triggers KEDA `Fallback=True`, holding `currentReplicasIfHigher` (`>= 2`) |
| `RECOVERING` | Fresh valid telemetry restored | `200 OK`, `effectiveQueueDepth = <accumulated>` | Clears `Fallback`, scales up to drain backlog, stabilizes to `HEALTHY` |

An auxiliary endpoint `GET /api/v1/keda/safe-queue-depth` always returns `200 OK` with `effectiveQueueDepth >= 10` during degraded states for non-503 consumers and monitoring.
