# Prompt 11 Recovery Verification Report — Event-Driven Workload

- **Project:** Event-Driven Workload Scaling with Metric Source Reliability
- **Workspace:** `A:\Event-Driven-Workload`
- **Cluster:** `docker-desktop` (`desktop-control-plane`, Kubernetes `v1.36.1`, KEDA `2.21.0`)
- **Namespace:** `event-driven-workload`
- **Experiment Runner:** [`scripts/run-recovery-experiments.ps1`](file:///A:/Event-Driven-Workload/scripts/run-recovery-experiments.ps1)
- **Artifacts:**
  - Time-series CSV: [`reports/recovery-results.csv`](file:///A:/Event-Driven-Workload/reports/recovery-results.csv)
  - Execution Log: [`reports/recovery-execution.log`](file:///A:/Event-Driven-Workload/reports/recovery-execution.log)
  - Summary JSON: [`reports/recovery-summary.json`](file:///A:/Event-Driven-Workload/reports/recovery-summary.json)

---

## 1. Verification Protocol

Executed sequentially in isolated runs (**75-job backlog** per run, `jobType=recovery-R*`, `sleepMs=2800`) across all three supported hard/structural failure classes:
- **R1:** HTTP 503 Unavailable (`POST /api/fault/enable`)
- **R2:** Timeout (`POST /failure/latency` with `latencyMs=3500` > `REQUEST_TIMEOUT_MS=1500`)
- **R3:** Malformed Metric Payload (`POST /failure/malformed/enable`)

Between each scenario: `POST /api/fault/reset`, Redis `FLUSHDB`, and verified clean `NORMAL/HEALTHY`, `KedaReady=True`, `KedaFallback=False`, and `worker-deployment` `1/1` baseline before the next test.

---

## 2. Recovery Verification Summary (`R1`–`R3`)

| Scenario | Precondition Healthy? | Backlog Submitted | Degraded Observed (`Fallback=True`) | Restored At (UTC) | Metric 200 OK (ms) | Adapter `NORMAL` (ms) | KEDA `Fallback -> False` (ms) | HPA Metric Scaling Resumed (ms) | Full Queue Drain After Restore (ms) | Unique Completed (`DLQ` / `DupLogs` / `Retries`) | Final Verdict |
|---|---|---:|---|---|---|---|---|---|---:|---|:---:|
| **R1: HTTP 503** | `True` (`1/1`) | 75 | `SAFE_DEGRADED` (`HTTP_ERROR`, `fb=True`, `failCnt=12`) | `2026-11-26T18:35:51.459Z` | 43,554 | 74,504 | 74,504 | 74,504 (`ValidMetricFound`) | 43,554 | `75/75` (`0` / `0` / `0`) | **PASS** |
| **R2: Timeout (3500ms)** | `True` (`1/1`) | 75 | `SAFE_DEGRADED` (`TIMEOUT`, `fb=True`, `failCnt=9`) | `2026-11-26T18:39:50.146Z` | 35,210 | 50,577 | 35,210 (`RECOVERING`) | 35,210 (`ValidMetricFound`) | 35,210 | `75/75` (`0` / `0` / `0`) | **PASS** |
| **R3: Malformed JSON** | `True` (`1/1`) | 75 | `SAFE_DEGRADED` (`INVALID_PAYLOAD`, `fb=True`, `failCnt=6`) | `2026-11-26T18:42:16.189Z` | 9,201 | 9,201 | 9,201 | 9,201 (`ValidMetricFound`, `cur=2->des=4`) | 91,142 | `75/75` (`0` / `0` / `0`) | **PASS** |

---

## 3. Before-Failure, Degraded-Mode, and Recovered-State Evidence

### R1: HTTP 503 Recovery (`75/75` Jobs)
1. **Before Failure (`18:32:52.232Z`..`18:33:02.888Z`):** Clean baseline `NORMAL/HEALTHY`, `Fallback=False`, `cur=1 des=1`. After 75-job submission: `redis=71`, `eff=51`, `AdapterDesiredReplicas=6`, `HPA cur=5 des=5`.
2. **Degraded Mode (`18:33:46Z`..`18:35:22Z`):** `metric-source` returned HTTP `503`. Adapter entered `DEGRADED/SAFE_DEGRADED` (`reason=HTTP_ERROR`, `eff=43`, HTTP `503` to KEDA). KEDA activated `Fallback=True` (`failCnt=6 -> 12`), holding `cur=5 des=5 spec=5 ready=5` while workers continued processing all `75/75` jobs (`redis` drained `37 -> 27 -> 0`).
3. **Recovery (`18:35:51.459Z` -> `18:37:06.264Z`):** Because the queue finished draining during the outage (`eff=43 -> raw=0`), the adapter first treated the `43 -> 0` step conservatively (`FALSE_ZERO_ANOMALY`) before confirming zero and transitioning cleanly back to `NORMAL/HEALTHY`, clearing KEDA `Fallback=False` (`failCnt=0`), resuming `ValidMetricFound`, and stepping HPA down cleanly (`5 -> 3 -> 1`). All `75/75` submitted UUIDs verified in Redis `jobs:processed:*` (`0` DLQ, `0` duplicate completions in worker logs, `0` retries).

### R2: Timeout (`3500ms`) Recovery (`75/75` Jobs)
1. **Before Failure (`18:37:45.700Z`..`18:37:57.272Z`):** Healthy baseline `1/1`, post-submit `redis=69`, `eff=63`, `des=5`.
2. **Degraded Mode (`18:38:11Z`..`18:39:21Z`):** `metric-source` timed out (`msHttp=408`). Adapter transitioned to `DEGRADED/SAFE_DEGRADED` (`TIMEOUT`, `eff=63`, KEDA HTTP `503`), KEDA triggered `Fallback=True` (`failCnt=5 -> 9`), and `5/5` worker pods processed the backlog to `75/75` (`dlq=0`).
3. **Recovery (`18:39:50.146Z` -> `18:40:40.749Z`):** After fault reset, `metric-source` returned `200 OK`, adapter explicitly entered **`RECOVERING / RECOVERING`** (`18:39:54.636Z`, `fb=False`, `failCnt=0`, `ValidMetricFound`), then stabilized to **`NORMAL / HEALTHY`** (`50,577ms` from restore) as HPA ramped workers smoothly down (`5 -> 4 -> 3`).

### R3: Malformed Metric Payload Recovery (`75/75` Jobs)
1. **Before Failure (`18:41:14.700Z`..`18:41:27.114Z`):** Healthy baseline `1/1`, post-submit `redis=69`, `eff=67`.
2. **Degraded Mode (`18:41:34Z`..`18:42:01Z`):** `metric-source` returned truncated JSON (`{"queueDepth":"malformed-nan","timestamp":`). Adapter transitioned to `DEGRADED/SAFE_DEGRADED` (`INVALID_PAYLOAD`, `eff=67`, HTTP `503`), KEDA activated `Fallback=True` (`failCnt=4 -> 6`), and workers actively drained `63 -> 55 -> 45` (`cur=2 des=2`).
3. **Mid-Backlog Recovery & Dynamic Rescaling (`18:42:16.189Z` -> `18:43:47.381Z`):** Restored while `33` jobs were still queued in Redis! Because telemetry immediately reported non-zero backlog (`31`), **recovery took only `9.2s`** (`MetricRecoveryMs=9201`, `AdapterHealthyMs=9201`, `KedaFallbackClearedMs=9201`, `HpaNormalScalingResumedMs=9201`):
   - `KEDA` cleared `Fallback: True -> False` (`failCnt=0`).
   - `HPA` immediately resumed normal queue-driven scale-up (**`cur=2 -> des=4 spec=4`** at `18:42:20.236Z` when `eff=31`).
   - Remaining queue drained cleanly (`33 -> 27 -> 13 -> 0` by `18:43:47.331Z`, `75/75` unique processed, `0` DLQ, `0` duplicates, `0` retries) and HPA cooled back down to `1/1`.

---

## 4. Conclusions

- Across **HTTP 503 (R1)**, **Timeout (R2)**, and **Malformed Payload (R3)**, the full control loop cleanly executed: `Healthy -> Degraded + KEDA Fallback=True (workers continue processing) -> Fault Cleared -> RECOVERING/NORMAL + Fallback=False -> HPA ValidMetricFound Rescaling -> Full Backlog Drain (0 duplicates, 0 lost/DLQ) -> Scale-Down to 1`.
- **Timing Observation:** When backlog drains down to `0` *during* an outage (`R1`, `R2`), recovery to `NORMAL` takes ~`50–75s` because `MetricFreshnessValidator` applies `falseZeroConfirmationPolls=15` (~30s guard) before trusting an abrupt drop from pre-outage `lastHealthyQueueDepth` to `0`. When backlog remains `> 0` upon restoration (`R3`), recovery and KEDA `Fallback=False` take under `~9.2s` and HPA immediately scales workers to finish draining.
