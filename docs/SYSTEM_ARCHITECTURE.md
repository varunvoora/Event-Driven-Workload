# System Architecture — Event-Driven Workload

- **Cluster Platform:** Docker Desktop Kubernetes `v1.36.1` (`desktop-control-plane`), Containerd `2.3.1`
- **Autoscaler Engine:** KEDA `2.21.0` (`keda` namespace: `keda-operator`, `keda-metrics-apiserver`, `keda-admission`)
- **Authoritative Manifests:** [`kubernetes/`](file:///A:/Event-Driven-Workload/kubernetes/)

---

## 1. Two-Plane Architecture Diagram

```mermaid
flowchart LR
    P["workload-producer (ClusterIP :8080)"] -->|RPUSH jobs| R[("redis:7-alpine :6379")]
    R -->|BLPOP jobs + SETNX locks| W["worker-service (Deployment: worker-deployment, 1..10 pods)"]
    W -->|Exhausted retries| DLQ[("jobs:dlq in Redis")]
    R -->|LLEN jobs| MS["metric-source (ClusterIP :8080)"]
    MS -->|Poll /health & /metrics/queue-depth every 2s| MRA["metric-reliability-adapter (State Machine + Floor)"]
    MRA -->|GET /api/v1/keda/queue-depth every 5s| KEDA["KEDA 2.21.0 Operator + Metrics API Server"]
    KEDA -->|External metric s0-metric-api-effectiveQueueDepth & Fallback| HPA["HPA (keda-hpa-worker-scaledobject)"]
    HPA -->|Scales replicas 1..10| W
```

## 2. Technology Stack

| Layer | Technology | Version / Configuration |
|---|---|---|
| Language & Runtime | Java (Oracle JDK) | `21.0.2` (LTS) |
| Application Framework | Spring Boot (Web, Validation, Actuator, Data Redis) | `3.5.6` |
| Build Tool | Apache Maven Multi-Module | `3.9.16` (`8` modules) |
| Queue & Idempotency Store | Redis | `redis:7-alpine` |
| Orchestrator | Docker Desktop Kubernetes | `v1.36.1` |
| Event-Driven Autoscaler | KEDA (`metrics-api` scaler + `spec.fallback`) | `2.21.0` |
| Test Frameworks | JUnit 5, AssertJ, MockMvc / RestClient, PowerShell harness | Surefire + Failsafe + live K8s scripts |

## 3. Component & Interface Summary

1. **Data Plane (`workload-producer -> redis -> worker-service`):**
   - Producer assigns UUID `jobId`, timestamp, and `attempt=1`, returning `201 Created` (`503` if Redis is down).
   - Worker polls with `BLPOP` (`timeout=2s`, concurrency `2`), claims `jobs:processed:inflight:<id>`, executes work (`800ms` base delay or payload `sleepMs`, `5000ms` timeout), writes idempotency key `jobs:processed:<id>` (`TTL=3600s`), and decouples queue processing completely from `metric-source` or adapter availability.
2. **Control Plane (`redis -> metric-source -> metric-reliability-adapter -> KEDA -> HPA -> worker-deployment`):**
   - `metric-source` reads Redis `LLEN jobs`, injects sequence numbers (`seq`), and supports deterministic fault endpoints for testing.
   - `metric-reliability-adapter` polls upstream every `2000ms` (`1500ms` timeout), runs `ReliabilityStateMachine` (`NORMAL`, `DEGRADED_STALE`, `SAFE_DEGRADED`, `RECOVERING`), and serves `/api/v1/keda/queue-depth`.
   - `worker-scaledobject` polls `/api/v1/keda/queue-depth` every `5s` (`targetValue="10"`, `minReplicaCount=1`, `maxReplicaCount=10`, `cooldownPeriod=30s`) with native KEDA fallback (`failureThreshold=3`, `replicas=2`, `behavior=currentReplicasIfHigher`).

## 4. Authoritative KEDA & ConfigMap Controls

Full configuration keys reside in [`kubernetes/configmap.yaml`](file:///A:/Event-Driven-Workload/kubernetes/configmap.yaml) and [`kubernetes/worker-scaledobject.yaml`](file:///A:/Event-Driven-Workload/kubernetes/worker-scaledobject.yaml), with live verified contracts documented in [`reports/interface-contracts.md`](file:///A:/Event-Driven-Workload/reports/interface-contracts.md).
