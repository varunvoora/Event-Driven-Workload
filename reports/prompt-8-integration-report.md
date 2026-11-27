# Prompt 8 Integration & Configuration Resolution Report — Event-Driven Workload

- **Project:** Event-Driven Workload Scaling with Metric Source Reliability
- **Workspace:** `A:\Event-Driven-Workload`
- **Cluster Context:** `docker-desktop` (`desktop-control-plane`, Kubernetes `v1.36.1`, KEDA `2.21.0`)
- **Namespace:** `event-driven-workload`
- **Timestamp:** `2026-11-26T22:43:00+05:30`

---

## 1. Configuration Inconsistencies Resolved

| Issue from Prompt 7 | Resolution Applied | Result |
|---|---|---|
| Duplicate manifest directories (`k8s/` vs `kubernetes/`) | Designated `kubernetes/` as the **single authoritative manifest directory**; removed deprecated `k8s/` directory | Eliminated dual-manifest drift across all Deployments, Services, and `ScaledObject` |
| `scripts/deploy.ps1` and `README.md` referenced `k8s/` | Updated `scripts/deploy.ps1` to apply `kubernetes/namespace.yaml`, `kubernetes/configmap.yaml`, all split `-deployment.yaml`/`-service.yaml` manifests, and `kubernetes/worker-scaledobject.yaml`; updated `README.md` tree | Deployment automation matches authoritative manifests |
| `ConfigMap` (`MAX_REPLICAS="5"`) contradicted `worker-scaledobject.yaml` (`maxReplicaCount: 10`) | Updated `MAX_REPLICAS: "10"` in `kubernetes/configmap.yaml` and validated with `kubectl apply --dry-run=server`, then applied to cluster and restarted `metric-reliability-adapter` | Adapter upper bound (`10`) aligns with KEDA `ScaledObject` and HPA `maxReplicas: 10` |
| Stale `event-driven-workload/worker-service:1.0` image | Rebuilt `worker-service:1.0` from current sources (including atomic `JobIdempotencyService` + `RedisJobConsumer` concurrency claim/release hardening), imported into `desktop-control-plane` `k8s.io` containerd, and restarted `deployment/worker-deployment` | Live `worker-deployment` pod runs updated `:1.0` image (`1/1 Running`, `0` restarts) |

---

## 2. Verification of Prompt 8 Requirements (1–13)

1. **Authoritative Manifest Directory:** `A:\Event-Driven-Workload\kubernetes\` (13 YAML files).
2. **No Conflicting Versions:** Removed `k8s/` directory; only `kubernetes/` contains Kubernetes manifests.
3. **Working Services Preserved:** Existing `redis`, `workload-producer`, and `metric-source` pods and Services preserved without unnecessary restarts.
4. **Images, Tags, `imagePullPolicy`:**
   - `redis:7-alpine` (`IfNotPresent`)
   - `event-driven-workload/workload-producer:1.0` (`IfNotPresent`)
   - `event-driven-workload/metric-source:1.0` (`IfNotPresent`)
   - `event-driven-workload/worker-service:1.0` (`IfNotPresent`, rebuilt & imported)
   - `event-driven-workload/metric-reliability-adapter:1.0` (`IfNotPresent`)
5. **Redis Connection & Queue Settings:** Shared across Producer, Worker, and Metric Source via `event-driven-workload-config` ConfigMap: `REDIS_HOST=redis`, `REDIS_PORT=6379`, `REDIS_QUEUE_KEY=jobs`, `REDIS_DLQ_KEY=jobs:dlq`, `PROCESSED_KEY_PREFIX=jobs:processed:`.
6. **Service URLs:**
   - `METRIC_SOURCE_URL`: `http://metric-source.event-driven-workload.svc.cluster.local:8080/metrics/queue-depth`
   - `METRIC_SOURCE_HEALTH_URL`: `http://metric-source.event-driven-workload.svc.cluster.local:8080/health`
   - KEDA trigger `url`: `http://metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080/api/v1/keda/queue-depth`
7. **KEDA `metrics-api` Trigger Configuration:** `format: json`, `valueLocation: effectiveQueueDepth`, `targetValue: "10"`, `activationTargetValue: "0"`, `timeout: 2s`, `pollingInterval: 5`, `cooldownPeriod: 30`.
8. **`scaleTargetRef` & Worker Deployment:** `scaleTargetRef` points to `apps/v1` `Deployment` `worker-deployment` (`kubernetes/worker-deployment.yaml`).
9. **Replica Bounds:** `minReplicaCount: 1`, `maxReplicaCount: 10` on both `ScaledObject` and HPA `keda-hpa-worker-scaledobject`, aligned with `MIN_REPLICAS="1"` and `MAX_REPLICAS="10"` in `ConfigMap`.
10. **Fallback Policy:** `failureThreshold: 3`, `replicas: 2`, `behavior: currentReplicasIfHigher` on `ScaledObject`.
11. **Accumulation-Aware Minimum Replica Floor:** Verified in `ReliabilityStateMachine` (`effectiveQueueDepth = Math.max(lastHealthyQueueDepth, config.safeFloorQueueDepth())` with `SAFE_FLOOR_QUEUE_DEPTH="10"`) and `ScalingPolicyCalculator.calculateProtectedReplicas` (`min(maxReplicas, max(minReplicas, max(currentReplicas, desired)))`), plus KEDA `spec.fallback` (`replicas: 2`, `behavior: currentReplicasIfHigher`) when adapter returns HTTP `503` in `SAFE_DEGRADED`.
12. **Readiness & Liveness Probes:**
    - `redis`: `exec: ["redis-cli", "ping"]`
    - All 4 Spring Boot deployments: `startupProbe` (`/actuator/health/liveness`), `readinessProbe` (`/actuator/health/readiness`), `livenessProbe` (`/actuator/health/liveness`) on HTTP port `8080`.
13. **Namespace Consistency:** Every manifest in `kubernetes/` declares `namespace: event-driven-workload`, matching `namespace.yaml` and KEDA trigger FQDN.

---

## 3. Actual Deployed Configuration & Live Interface Probe Results

Verified after rollouts (`2026-11-26T17:12Z` UTC / `22:42` IST):

- **Endpoints (`kubectl get endpoints -n event-driven-workload`):**
  - `redis`: `10.244.0.5:6379`
  - `workload-producer`: `10.244.0.6:8080`
  - `metric-source`: `10.244.0.8:8080`
  - `worker-service`: `10.244.0.14:8080`
  - `metric-reliability-adapter`: `10.244.0.15:8080`
- **Live Interface Probes (via `kubectl port-forward`):**
  - **Producer -> Redis (`GET /health`, `GET /api/jobs/stats`):** `status="UP"`, `redisStatus="UP"`, `queueKey="jobs"`, `currentQueueDepth=0`.
  - **Redis -> Metric Source (`GET /api/v1/stats`):** `queueDepth=0`, `status="available"`, `simulatedStale=false`, `simulatedFalseZero=false`.
  - **Metric Source -> Reliability Adapter (`GET /api/reliability/status`, `GET /api/v1/keda/queue-depth`):** `mode="NORMAL"`, `state="HEALTHY"`, `metricSourceHealthy=true`, `observedReplicas=1`, `desiredReplicas=1`, `reconciled=true`, `effectiveQueueDepth=0`.
  - **Adapter -> KEDA (`ScaledObject/worker-scaledobject` + `HPA/keda-hpa-worker-scaledobject`):** `Ready=True`, `Fallback=False`, `HPAActive=True`, metric `s0-metric-api-effectiveQueueDepth` status `Happy` (`failures=0`), HPA `TARGETS=0/10 (avg)`, `MINPODS=1`, `MAXPODS=10`, `REPLICAS=1`.
  - **Redis -> Worker (`GET /api/worker/stats`):** `workerId="worker-deployment-7598d44cfb-8x2x5"`, `queueKey="jobs"`, `running=true`, `redisConnected=true`, `processingDelayMs=800`, `jobTimeoutMs=5000`, `maxRetries=3`.

---

## 4. Remaining / Unresolved Items to Note

1. **Staged Failure Threshold Semantics (`ConfigMap` vs `ScaledObject`):** `ConfigMap` uses `FAILURE_THRESHOLD: "2"` while `worker-scaledobject.yaml` sets `fallback.failureThreshold: 3`. This creates a deliberate two-stage escalation (adapter absorbs 1 failure as `DEGRADED_STALE`, emits HTTP `503` starting at failure 2, and KEDA enters native `Fallback` after 3 `503` scrapes). Similarly, `SAFE_FLOOR_QUEUE_DEPTH="10"` yields `ceil(10/10) = 1` replica during brief `DEGRADED_STALE`, whereas KEDA `fallback.replicas=2` enforces 2 replicas during `SAFE_DEGRADED` outages.
2. **Live Kubernetes Negative Test Suite Execution Pending:** `KubernetesNegativeCampaignIT` (`-Dk8s.it=true`, NT-1 through NT-5) has not yet been executed against this freshly reconciled deployment and updated `worker-service:1.0` image.
3. **Helper Scripts (`run-load.ps1`, `inject-failure.ps1`, `recover.ps1`):** Require active `kubectl port-forward` sessions on `localhost:8081..8083` when invoked manually.
4. **HPA Scale-Up Latency / KEDA Metrics Caching (`pollingInterval: 5`, `fallback: 3`):** On recovery or outage, KEDA reacts on 5s polling + HPA sync cadence; `worker-scaledobject.yaml` intentionally keeps `cooldownPeriod: 30` and `scaleDown.stabilizationWindowSeconds: 15`.
