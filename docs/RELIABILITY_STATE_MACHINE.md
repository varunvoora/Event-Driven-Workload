# Reliability Controller State Machine

The Reliability Controller (`metric-reliability-adapter`) continuously monitors `metric-source` health and queue-depth telemetry, protects worker capacity when telemetry is unreliable, and reconciles accumulated backlog upon recovery.

## 1. States & Operational Modes

| High-Level Mode (`OperationalMode`) | Internal State (`ReliabilityState`) | Meaning | KEDA `/api/v1/keda/queue-depth` Output |
|---|---|---|---|
| **`NORMAL`** | `HEALTHY` | Metric source returns `200 OK`, fresh timestamp, and consistent depth | `200 OK`, `effectiveQueueDepth = <raw>` |
| **`DEGRADED`** | `DEGRADED_STALE` | Transient error / timeout / stale / false-zero (`1 <= failures < failureThreshold`) | `200 OK`, `effectiveQueueDepth = max(lastHealthy, 10)` |
| **`DEGRADED`** | `SAFE_DEGRADED` | Sustained outage (`failures >= failureThreshold`) | `503` (triggers KEDA `spec.fallback`) & `protectedFloorDepth >= 10` |
| **`RECOVERING`** | `RECOVERING` | Telemetry restored (`1 <= successes < recoverySuccessThreshold`) | `200 OK`, `effectiveQueueDepth = <accumulated>` |

---

## 2. State Transition Diagram

```mermaid
stateDiagram-v2
    [*] --> NORMAL : Initialize (observed >= minReplicas)

    NORMAL --> DEGRADED : HTTP 503 / Timeout / Connection Error /\nStale Timestamp / False-Zero Collapse\n(DEGRADED_STALE on 1st failure;\nSAFE_DEGRADED at consecutiveFailures >= failureThreshold)

    DEGRADED --> DEGRADED : Consecutive failures continue\n(Never interpret unavailable metric as 0;\nhold protected replicas >= minReplicas)

    DEGRADED --> RECOVERING : Valid, fresh, non-anomalous sample\n(Reconcile accumulated queue backlog)

    RECOVERING --> DEGRADED : Failure / stale / anomaly during recovery

    RECOVERING --> NORMAL : Consecutive healthy polls >= recoverySuccessThreshold\n(Resume normal scaling & allow safe drain)
```

---

## 3. Transition & Safe Scaling Policy Table

| From Mode | Trigger / Guard | To Mode | Scaling & Reconciliation Action |
|---|---|---|---|
| `NORMAL` | Fresh sample (`age <= 10s`, valid depth) | `NORMAL` | `desired = clamp(ceil(depth / 10), 1, 5)`; reconcile `observed -> desired` |
| `NORMAL` | `HTTP 5xx` / `Timeout` / `Stale` / `False-Zero` | `DEGRADED` | Never substitute `0`; set `effectiveQueueDepth = max(lastHealthy, 10)`; hold `>= max(observed, 1)` |
| `DEGRADED` | `consecutiveFailures >= failureThreshold (2)` | `DEGRADED` (`SAFE_DEGRADED`) | Emit `503` on `/api/v1/keda/queue-depth` so KEDA `Fallback=True` enforces `currentReplicasIfHigher`; reject scale-down |
| `DEGRADED` | Fresh, valid `200 OK` sample | `RECOVERING` | Expose actual accumulated queue depth; reconcile `SCALE_UP` if backlog grew |
| `RECOVERING` | `consecutiveSuccesses >= recoverySuccessThreshold (2)` | `NORMAL` | Stabilize; allow gradual scale-down to `minReplicas = 1` as queue drains |
| `RECOVERING` | Any telemetry fault before stabilization | `DEGRADED` | Return immediately to `DEGRADED` floor protection |

---

## 4. Retry Idempotency & Reconciliation Guarantees

- **Idempotent Reconciliation (`Idempotency-Key`):** Retrying `POST /api/reliability/reconcile` with the same `Idempotency-Key` header returns the cached decision without re-polling `metric-source`, incrementing counters, or duplicating audit transitions.
- **Idempotent Target Scaling (`ScalingTargetGateway`):** Comparing `observedReplicas` vs `desiredReplicas` yields `NO_OP` when already equal, `SCALE_UP` when `desired > observed`, `HOLD_PROTECTED_FLOOR` when `DEGRADED` prevents shrinking below `observed`, and `SCALE_DOWN` only in `NORMAL` or `RECOVERING`.
- **Auditability:** Every transition is recorded as an immutable `AuditEvent` / `StateTransitionRecord` and exposed via `GET /api/reliability/transitions` and `GET /audit`.
