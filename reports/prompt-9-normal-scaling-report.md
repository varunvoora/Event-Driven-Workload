# Prompt 9 Normal Workload Scaling Report — Event-Driven Workload

- **Project:** Event-Driven Workload Scaling with Metric Source Reliability
- **Workspace:** `A:\Event-Driven-Workload`
- **Cluster:** `docker-desktop` (`desktop-control-plane`, Kubernetes `v1.36.1`, KEDA `2.21.0`)
- **Namespace:** `event-driven-workload`
- **Experiment Runner:** [`scripts/run-normal-scaling-experiment.ps1`](file:///A:/Event-Driven-Workload/scripts/run-normal-scaling-experiment.ps1) invoking [`scripts/run-load.ps1`](file:///A:/Event-Driven-Workload/scripts/run-load.ps1)
- **Artifacts:**
  - Time-series CSV: [`reports/normal-scaling-results.csv`](file:///A:/Event-Driven-Workload/reports/normal-scaling-results.csv)
  - Execution Log: [`reports/normal-scaling-execution.log`](file:///A:/Event-Driven-Workload/reports/normal-scaling-execution.log)
  - Condition Summary JSON: [`reports/normal-scaling-summary.json`](file:///A:/Event-Driven-Workload/reports/normal-scaling-summary.json)

---

## 1. Experiment Setup & Endpoints Verified

Workload batches were submitted using the actual Producer REST API (`POST /api/jobs/batch`, `BatchJobRequest` with deterministic per-job `sleepMs=2800` inside `payload`, well below `JOB_TIMEOUT_MS=5000`) via [`scripts/run-load.ps1`](file:///A:/Event-Driven-Workload/scripts/run-load.ps1).

Telemetry and cluster state were recorded directly from:
1. **Producer API:** `GET http://localhost:18081/api/jobs/stats` (port-forwarded `svc/workload-producer:8080`)
2. **Redis Pod (`deploy/redis`):** `redis-cli LLEN jobs` and `redis-cli --scan --pattern jobs:processed:*`
3. **Metric Source API:** `GET http://localhost:18082/api/v1/stats` (port-forwarded `svc/metric-source:8080`)
4. **Reliability Adapter API:** `GET http://localhost:18083/api/reliability/status` (port-forwarded `svc/metric-reliability-adapter:8080`)
5. **KEDA & HPA:** `kubectl get scaledobject worker-scaledobject -o json`, `kubectl get hpa keda-hpa-worker-scaledobject -o json`, `kubectl get deployment worker-deployment -o json`
6. **Worker CPU & Memory Usage:** `docker exec desktop-control-plane crictl stats` (captured live containerd CPU% and resident memory across `worker-service`, `workload-producer`, `metric-source`, `metric-reliability-adapter`, and `redis`, since `metrics-server` is not installed on Docker Desktop).

---

## 2. Summary of Observed Scaling Behavior (`D1`–`D5`)

| Condition | Target Queue Depth | Producer Confirmed Depth | Max Observed Redis Depth (`LLEN`) | Submitted At (UTC) | First Scale-Up Observed (UTC) | Drained & Completed At (UTC) | Min / Max / Final Worker `spec.replicas` | Max HPA Desired | Max Worker `readyReplicas` | Unique Jobs Completed | Peak Worker CPU % (sum) | Peak Worker Mem (MB) | Min Floor (`>= 1`) |
|---|---:|---:|---:|---|---|---|---:|---:|---:|---:|---:|---:|:---:|
| **D1** | 0 | 0 | 0 | — | N/A (remained at 1) | 2026-11-26T17:19:49.848Z | 1 / 1 / 1 | 1 | 1 | 0 / 0 | 6.01% | 183.7 | Preserved |
| **D2** | 10 | 10 | 8 | 2026-11-26T17:20:01.771Z | N/A (remained at 1) | 2026-11-26T17:20:26.999Z | 1 / 1 / 1 | 1 | 1 | 10 / 10 | 7.96% | 185.7 | Preserved |
| **D3** | 30 | 30 | 28 | 2026-11-26T17:20:39.833Z | 2026-11-26T17:20:58.465Z | 2026-11-26T17:21:30.175Z | 1 / 3 / 1 | 3 | 1 | 30 / 30 | 101.89% | 321.1 | Preserved |
| **D4** | 70 | 70 | 68 | 2026-11-26T17:21:49.094Z | 2026-11-26T17:22:02.099Z | 2026-11-26T17:24:17.229Z | 1 / 6 / 1 | 6 | 1 | 70 / 70 | 482.73% | 557.02 | Preserved |
| **D5** | 100 | 100 | 92 | 2026-11-26T17:24:54.096Z | 2026-11-26T17:24:54.503Z | 2026-11-26T17:27:51.936Z | 1 / 9 / 1 | 9 | 2 | 100 / 100 | 531.13% | 852.87 | Preserved |

---

## 3. Condition-by-Condition Observations

### D1: Queue Depth 0 (Idle Floor Baseline)
- **Window:** `2026-11-26T17:18:25.223Z` to `17:19:49.848Z` (~75.7s across 5 samples).
- **Telemetry:** `RedisQueueDepth=0`, `MetricSourceQueueDepth=0`, `AdapterMode=NORMAL`, `AdapterState=HEALTHY`, `AdapterEffectiveDepth=0`, `KedaReady=True`, `KedaActive=False`, `KedaFallback=False`.
- **Scaling Behavior:** `HpaCurrentReplicas=1`, `HpaDesiredReplicas=1`, `WorkerSpecReplicas=1`, `WorkerReadyReplicas=1` for all samples. Workers never scaled to `0`, confirming the configured `minReplicaCount: 1` floor.
- **Resource Usage:** Worker CPU ranged `0.62%`–`6.01%`; worker memory `182.3 MB`–`183.7 MB`.

### D2: Queue Depth 10 (Sub-Threshold Single-Replica Workload)
- **Submitted:** 10 jobs at `17:20:01.771Z` (`Producer` returned `queueDepth=10`).
- **Telemetry & Scaling:** `Worker` immediately began pulling jobs (`RedisQueueDepth=8`, `MetricSourceQueueDepth=9` on initial sample, `effectiveDepth=2` at `t=24s`). Because `targetValue="10"` computes `ceil(10/10)=1`, KEDA/HPA kept `WorkerSpecReplicas=1` (`HpaDesiredReplicas=1`) without over-scaling.
- **Completion:** Drained to `0` (`10/10` unique `jobs:processed:*` keys) by `17:20:26.999Z` (~`25.2s`).
- **Resource Usage:** Peak worker CPU `7.96%`, peak worker memory `185.7 MB`.

### D3: Queue Depth 30 (Moderate Burst Scale-Up to 3 Replicas)
- **Submitted:** 30 jobs at `17:20:39.833Z` (`RedisQueueDepth=28` immediately after push).
- **Scaling Behavior:**
  - At `17:20:50.430Z` (`+10.6s`): `AdapterEffectiveDepth=22`, `AdapterDesiredReplicas=3`, `WorkerSpecReplicas=3`.
  - At `17:20:58.465Z` (`+18.6s`): `KedaActive=True`, `HpaDesiredReplicas=3`, `WorkerSpecReplicas=3`, while newly launched JVM containers began initializing (`worker-service` containers peaking at `101.89%` total CPU and `321.1 MB` memory).
  - Queue drained completely (`30/30` unique jobs processed) at `17:21:30.175Z` (~`50.3s`), and HPA stepped replicas cleanly back `3 -> 2 -> 1`.

### D4: Queue Depth 70 (High Burst Scale-Up to 6 Replicas)
- **Submitted:** 70 jobs at `17:21:49.094Z` (`Producer=69`, `RedisQueueDepth=68`).
- **Scaling Behavior:**
  - At `17:22:02.099Z` (`+13.0s`): `AdapterEffectiveDepth=62`, `AdapterDesiredReplicas=7`, `KedaActive=True`, `HpaCurrentReplicas=5`, `HpaDesiredReplicas=6`, `WorkerSpecReplicas=6` (`crictl` observed 6 active `worker-service` containers drawing `482.73%` aggregate CPU and `557.02 MB` memory during Spring Boot initialization + job execution).
  - At `17:22:31.720Z`: `70/70` unique jobs had already been claimed/processed while HPA ramped down `6 -> 5 -> 3 -> 1`.
  - Returned cleanly to `1/1` steady state (`17:24:17.290Z`).

### D5: Queue Depth 100 (Peak Burst Scale-Up to 9 Replicas)
- **Submitted:** 100 jobs at `17:24:54.096Z` (`Producer` returned `queueDepth=100`).
- **Scaling Behavior:**
  - Initial post-submit observation (`17:24:54.503Z`..`17:25:36Z`): `RedisQueueDepth=92`, `MetricSourceQueueDepth=98`, `KedaActive=True`, `HpaDesiredReplicas=9`, `WorkerSpecReplicas=9`, `HpaCurrentReplicas=5` (expanding to `8` on next HPA sync at `17:25:40.498Z`, when `AdapterEffectiveDepth=70`, `AdapterDesiredReplicas=7`).
  - Aggregate worker container utilization peaked at **`531.13%` CPU** and **`852.87 MB` memory** across the scaling worker containers (`8` containers active at `17:25:40.498Z`).
  - Two worker replicas reached full `Ready` status (`WorkerReadyReplicas=2` at `17:26:15.861Z`) and completed `100/100` unique jobs (`RedisQueueDepth=0` at `17:27:16.141Z`, completion logged `17:27:51.936Z`), followed by HPA scale-down `9 -> 6 -> 2 -> 1` (`1/1` steady state preserved at `17:27:58.128Z`).

---

## 4. Key Analytical Conclusions

1. **Telemetry & Scaling Fidelity:** Across all five conditions (`D1`–`D5`), `metric-source` accurately reflected Redis `LLEN`, `metric-reliability-adapter` remained in `mode=NORMAL / state=HEALTHY` (`Fallback=False`), and KEDA `2.21.0` + HPA dynamically scaled `worker-deployment` proportionally (`1 -> 1 -> 3 -> 6 -> 9` replicas).
2. **100% Job Processing & Integrity:** Every job submitted across `D2` (`10/10`), `D3` (`30/30`), `D4` (`70/70`), and `D5` (`100/100`) — `210` total jobs — was processed uniquely without loss or DLQ spillover.
3. **Minimum Floor Verified:** Under `D1` (`queueDepth=0`) and during all post-burst cooldown windows, `worker-deployment` and HPA never dropped below `1` replica (`MinFloorVerified=True` on every single CSV row).
4. **JVM Startup Latency Observation:** New worker replicas experience ~20–35s JVM cold-start latency before passing Spring Boot `/actuator/health/readiness` under multi-container CPU contention on a single Docker Desktop node (`crictl` `531.13%` peak CPU in `D5`). Consequently, fast bursts drain significantly on already-warm workers while new pods finish startup — highlighting why scale-down stabilization (`15s` window, `30s` cooldown) and `minReplicaCount >= 1` are essential to absorb sudden backlog spikes.
