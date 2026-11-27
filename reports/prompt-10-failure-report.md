# Prompt 10 Metric-Source Failure Experiment Report — Event-Driven Workload

- **Project:** Event-Driven Workload Scaling with Metric Source Reliability
- **Workspace:** `A:\Event-Driven-Workload`
- **Cluster:** `docker-desktop` (`desktop-control-plane`, Kubernetes `v1.36.1`, KEDA `2.21.0`)
- **Namespace:** `event-driven-workload`
- **Experiment Runner:** [`scripts/run-failure-experiments.ps1`](file:///A:/Event-Driven-Workload/scripts/run-failure-experiments.ps1) (invoking [`scripts/run-load.ps1`](file:///A:/Event-Driven-Workload/scripts/run-load.ps1) and existing/extended `metric-source` fault APIs)
- **Artifacts:**
  - Time-series CSV: [`reports/metric-failure-results.csv`](file:///A:/Event-Driven-Workload/reports/metric-failure-results.csv)
  - Execution Log: [`reports/failure-injection-execution.log`](file:///A:/Event-Driven-Workload/reports/failure-injection-execution.log)
  - Summary JSON: [`reports/metric-failure-summary.json`](file:///A:/Event-Driven-Workload/reports/metric-failure-summary.json)

---

## 1. Test Fixture & Fault Isolation Setup

- **Pre-Fault Backlog:** Each experiment (`F1`–`F5`) submitted **70 jobs** (`POST /api/jobs/batch`, `sleepMs=2800`) prior to fault injection and waited ~4s for `metric-reliability-adapter` to record a fresh pre-fault backlog (`64–66` queued jobs).
- **Missing Scenario Added (Requirement 3):** `metric-source` already supported HTTP `503` (`/api/fault/enable`), latency timeouts (`/failure/latency`), stale metrics (`/failure/stale/enable`), and false-zero (`/failure/false-zero/enable`), but lacked malformed JSON payload injection (`F3`). Added deterministic `malformedMode` (`POST /failure/malformed/enable`, `/failure/malformed/disable`, cleared on `/api/fault/reset`) in [`MetricSourceController.java`](file:///A:/Event-Driven-Workload/metric-source/src/main/java/com/eventdriven/workload/metricsource/controller/MetricSourceController.java) and [`MetricSourceState.java`](file:///A:/Event-Driven-Workload/metric-source/src/main/java/com/eventdriven/workload/metricsource/service/MetricSourceState.java), plus parse-exception handling in [`RestClientMetricSourceClient.java`](file:///A:/Event-Driven-Workload/metric-reliability-adapter/src/main/java/com/eventdriven/workload/adapter/client/RestClientMetricSourceClient.java).
- **Strict Isolation:** After each condition, `POST /api/fault/reset` restored `metric-source`, verified `AdapterMode=NORMAL` and `KedaFallback=False`, drained remaining queued jobs to `0`, scaled `worker-deployment` back to `1/1`, and flushed Redis (`FLUSHDB`) before the next condition.

---

## 2. Observed Results Matrix (`F1`–`F5`)

| Test | Failure Condition | Pre-Fault Redis Depth | Fault Window Redis Depth | `metric-source` Response | Adapter State & Reason | `effDepth` / KEDA HTTP | KEDA `Ready / Active / Fallback` | HPA `Min/Max/Cur/Des` Replicas | Worker `Spec` Range | Unique Jobs Completed (`DLQ`) | Treated as Valid `0`? | Safety Result |
|---|---|---:|---:|---|---|---|---|---|---|---:|:---:|:---:|
| **F1** | HTTP 503 Unavailable | 66 | 60 -> 27 | `HTTP 503` | `DEGRADED / SAFE_DEGRADED` (`HTTP_ERROR`) | `64` / `503` | `True / True / True` | `1 / 10 / 1->5 / 5` | `1 -> 5` | 70/70 (`0`) | No (`NotTreatedAsValidZero=True`) | **PASS** |
| **F2** | Timeout (`3500ms > 1500ms`) | 66 | 58 -> 15 | Client timeout (`408`) | `DEGRADED / SAFE_DEGRADED` (`TIMEOUT`) | `64` / `503` | `True / True / True` | `1 / 10 / 1->6 / 6` | `1 -> 6` | 70/70 (`0`) | No (`NotTreatedAsValidZero=True`) | **PASS** |
| **F3** | Malformed Metric Payload | 66 | 60 -> 32 | `HTTP 200` invalid JSON | `DEGRADED / SAFE_DEGRADED` (`INVALID_PAYLOAD`) | `64` / `503` | `True / True / True` | `1 / 10 / 1->5 / 5` | `1 -> 5` | 70/70 (`0`) | No (`NotTreatedAsValidZero=True`) | **PASS** |
| **F4** | Stale Metric Data (`age=60s > 10s`) | 66 | 60 -> 20 | `HTTP 200` frozen `seq=244` | `DEGRADED / SAFE_DEGRADED` (`STALE_METRIC`) | `64` / `503` | `True / True / True` | `1 / 10 / 1->5 / 5` | `1 -> 5` | 70/70 (`0`) | No (`NotTreatedAsValidZero=True`) | **PASS** |
| **F5** | False-Zero With Backlog | 64 | 58 -> 28 | `HTTP 200` `queueDepth=0` | `DEGRADED` (`FALSE_ZERO_ANOMALY`) for ~30s -> flipped **`NORMAL / HEALTHY`** (`NONE`)! | `64/503` -> **`0 / 200`** | `True / True / False` | `1 / 10 / 1->5 / 5->4` | `1 -> 5 -> 4` | 70/70 (`0`) | **YES after ~30s!** | **FAIL** (`NotTreatedAsValidZero=False`) |

---

## 3. Detailed Condition Analysis & Failed Safety Identification

### F1: HTTP 503 Unavailable — PASS
- `metric-source` returned `503 Service Unavailable`. Adapter entered `DEGRADED / SAFE_DEGRADED` (`reason=HTTP_ERROR`), preserved `effectiveQueueDepth=64` (never `0`), and propagated HTTP `503` to KEDA.
- KEDA activated `Fallback=True` (`17:57:48Z`–`17:58:10Z`), HPA held `currentReplicas=5, desiredReplicas=5`, workers processed `70/70` jobs (`dlq=0`), and recovery restored `NORMAL/HEALTHY` + `Fallback=False`.

### F2: Metric Source Timeout (`3500ms` latency vs `1500ms` client timeout) — PASS
- `metric-source` delayed responses past `REQUEST_TIMEOUT_MS=1500ms`. Adapter classified `TIMEOUT`, transitioned to `SAFE_DEGRADED` (`effectiveQueueDepth=64`, HTTP `503`), KEDA set `Fallback=True` (`17:59:54Z`–`18:00:33Z`), and HPA maintained `6/6` worker replicas until `/api/fault/reset` restored `NORMAL` (`70/70` processed).

### F3: Malformed Metric Payload — PASS
- `metric-source` returned HTTP `200` with truncated JSON `{"queueDepth":"malformed-nan","timestamp":`. `RestClientMetricSourceClient` mapped the Jackson/HTTP conversion exception to `FailureReason.INVALID_PAYLOAD` rather than crashing or defaulting to `0`.
- Adapter entered `SAFE_DEGRADED` (`effDepth=64`, HTTP `503`), KEDA activated `Fallback=True` (`18:02:45Z`–`18:03:01Z`), HPA held `5` replicas, and `70/70` jobs completed cleanly after reset.

### F4: Stale Metric Data (`age=60s > 10s`) — PASS
- `metric-source` returned HTTP `200` with frozen timestamp (`18:03:22Z`) and sequence (`244`). `MetricFreshnessValidator` rejected age `> 10000ms` (`STALE_METRIC`).
- Adapter entered `SAFE_DEGRADED` (`effDepth=64`, HTTP `503`), KEDA entered `Fallback=True` (`18:04:52Z`–`18:05:25Z`), HPA held `5` replicas, and `70/70` jobs drained after reset.

### F5: False-Zero While Redis Contains Pending Jobs — **FAILED SAFETY CONDITION**
- **Initial Behavior (~30s):** After injecting `/failure/false-zero/enable` (`18:06:50Z`, Redis depth `64`), the adapter initially caught the abrupt `66 -> 0` drop as `FALSE_ZERO_ANOMALY`, entered `DEGRADED / SAFE_DEGRADED`, held `effDepth=64`, and returned HTTP `503` for the first 3 fault samples (`18:06:54Z`–`18:07:15Z`).
- **Safety Violation (`18:07:22.912Z` onward):**
  - Because `FALSE_ZERO_CONFIRMATION_POLLS=15` (`15 * 2s = 30 seconds`) expires solely by counting consecutive `0` samples without cross-checking Redis directly, polls `16+` satisfied `consecutiveZeroAfterLoad < 15 == false` in [`MetricFreshnessValidator.java`](file:///A:/Event-Driven-Workload/reliability-core/src/main/java/com/eventdriven/workload/core/policy/MetricFreshnessValidator.java).
  - At `18:07:22.912Z`—while Redis actually still held **`40` queued jobs** (`40 -> 34 -> 28`)—the adapter falsely accepted `queueDepth=0` as `NORMAL / HEALTHY` (`reason=NONE`), exposed `effectiveQueueDepth=0` (`HTTP 200`, `AdapterDesiredReplicas=1`) to KEDA, prevented KEDA `Fallback=True` from ever engaging (`KedaFallback=False`), and initiated scale-down (`workerSpec` dropped `5 -> 4` while `34` jobs remained queued).
- **Minimum Floor Note:** `worker-deployment` never scaled to `0` (`MinWorkerReplicas=1`, `MinHpaCurrent=1`) due to `minReplicaCount: 1`, and all `70/70` jobs finished after reset—**however, Condition 11 ("unavailable/false-zero metrics are not treated as valid zero queue depth") explicitly FAILED under sustained false-zero injection (`> 30s`)**.

---

## 4. Root Cause & Recommended Remediation for F5

- **Root Cause:** Purely counting consecutive zero readings (`FALSE_ZERO_CONFIRMATION_POLLS=15`) cannot distinguish a genuine gradual drain from a persistent (`> 30s`) false-zero metric source bug when queue drain itself was not observed stepping down cleanly (`prevDepth` stayed >= threshold before jumping to `0`).
- **Recommended Fix:** Require either (a) an independent out-of-band signal (e.g., direct Redis `LLEN` confirmation or worker `pendingJobs == 0` check via `worker-service /api/worker/stats`) before clearing `FALSE_ZERO_ANOMALY`, or (b) treat persistent `0` following an un-drained backlog as `SUSPECT_FALSE_ZERO` until health/worker verification confirms zero pending work.
