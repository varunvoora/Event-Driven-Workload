# Failure Injection & Recovery Guide

This guide documents all supported failure injection modes on `metric-source`, expected reliability adapter & KEDA state transitions, and verified recovery procedures.

---

## 1. Supported Fault Injection Modes (`metric-source`)

Assume `metric-source` is port-forwarded on `http://localhost:8082` and `metric-reliability-adapter` on `http://localhost:8083`:

| Failure Class | Endpoint & Payload | Adapter Detection Classification | Known Behavior & Ceiling |
| --- | --- | --- | --- |
| **HTTP 503 Outage** | `POST /api/fault/enable` | `HTTP_ERROR` -> `DEGRADED_STALE` (1st) -> `SAFE_DEGRADED` (2nd) | Adapter serves HTTP `503` on `/api/v1/keda/queue-depth`; KEDA activates `Fallback=True` after `3` failed scrapes (`replicas: 2`, `currentReplicasIfHigher`) |
| **Artificial Timeout** | `POST /failure/latency` `{"latencyMs": 3500}` | `TIMEOUT` (`> 1500ms` adapter client timeout) | Classified identically to hard outage; KEDA activates fallback cleanly |
| **Malformed Payload** | `POST /failure/malformed/enable` | `INVALID_PAYLOAD` (truncated JSON parse failure) | Mapped to `INVALID_PAYLOAD` (`SAFE_DEGRADED`), never coerced to `0` |
| **Stale Metric** | `POST /failure/stale/enable` `{"staleAgeSeconds": 60}` | `STALE_METRIC` (`age > 10000ms` or frozen `seq`) | Rejected immediately even though upstream returns HTTP `200` |
| **False-Zero Collapse** | `POST /failure/false-zero/enable` | `FALSE_ZERO_ANOMALY` while consecutive zero count `< 15` | **IMPORTANT LIMITATION:** Protected for `FALSE_ZERO_CONFIRMATION_POLLS=15` (`~30s`). Past `~30s`, `MetricFreshnessValidator` treats sustained `0` as confirmed empty (`F5` failure mode). |

Convenience script (port-forward active on `8082`/`8083`):
```powershell
.\scripts\inject-failure.ps1 -Mode 503
.\scripts\inject-failure.ps1 -Mode latency -LatencyMs 3500
.\scripts\inject-failure.ps1 -Mode malformed
.\scripts\inject-failure.ps1 -Mode stale -StaleAgeSeconds 60
.\scripts\inject-failure.ps1 -Mode false-zero
```

## 2. Recovery Verification Procedure

1. Restore `metric-source` to healthy live Redis reads:
   ```powershell
   .\scripts\recover.ps1 -MetricSourceUrl http://localhost:8082 -AdapterUrl http://localhost:8083
   ```
   *(Calls `POST /api/fault/reset`, clearing outage, latency, stale, malformed, and false-zero flags simultaneously.)*
2. Verify recovery transitions:
   - `metric-source /health` returns HTTP `200` (`status=UP`, `failureMode=false`).
   - `metric-reliability-adapter` logs `SAFE_DEGRADED -> RECOVERING -> NORMAL (HEALTHY)` after `RECOVERY_SUCCESS_THRESHOLD=2` healthy polls.
   - `ScaledObject/worker-scaledobject` flips `Fallback: True -> False` (`numberOfFailures: 0`).
   - HPA reason returns to `ValidMetricFound` and `worker-deployment` scales dynamically to finish draining remaining queued jobs before settling at `minReplicaCount=1`.

## 3. Automated Batch Experiments

- Full failure injection campaign (`F1..F5`): `.\scripts\run-failure-experiments.ps1`
- Full recovery campaign (`R1..R3`): `.\scripts\run-recovery-experiments.ps1`
