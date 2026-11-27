# Prompt 7 System Readiness Report — Event-Driven Workload

- **Project:** Event-Driven Workload Scaling with Metric Source Reliability
- **Workspace:** `A:\Event-Driven-Workload`
- **Report Timestamp:** `2026-11-26T22:25:00+05:30`
- **Policy Followed:** Inspection only — no running workloads were deployed, deleted, restarted, or modified during this readiness check.

---

## 1. Maven Module Status & Test Results

Verified via full offline reactor build (`C:\apache-maven-3.9.16\bin\mvn.cmd -o -Dmaven.clean.failOnError=false clean install` with `JAVA_HOME=C:\Program Files\Java\jdk-21`): **`BUILD SUCCESS`** (`04:15 min`).

| # | Maven Module | Packaging | Build Status | Tests Run | Failures / Errors / Skipped | Test Classes Verified |
|---|---|---|---|---:|---|---|
| 1 | `event-driven-workload` | `pom` | `SUCCESS` | — | — | Root aggregator / parent POM (`Spring Boot 3.5.6`, Java 21) |
| 2 | `reliability-core` | `jar` | `SUCCESS` | 6 | 0 / 0 / 0 | `OperationalModeTest` (1), `ReliabilityStateMachineTest` (3), `ScalingPolicyCalculatorTest` (2) |
| 3 | `workload-producer` | `jar` | `SUCCESS` | 10 | 0 / 0 / 0 | `JobControllerTest` (2), `RedisJobQueueRepositoryTest` (3), `WorkloadProducerIntegrationTest` (1), `WorkloadProducerServiceTest` (4) |
| 4 | `worker-service` | `jar` | `SUCCESS` | 9 | 0 / 0 / 0 | `JobIdempotencyServiceTest` (2), `NegativeConcurrencyRetryTest` (1), `RedisJobConsumerTest` (4), `WorkerIntegrationTest` (1), `WorkerStatusControllerTest` (1) |
| 5 | `metric-source` | `jar` | `SUCCESS` | 8 | 0 / 0 / 0 | `MetricSourceControllerTest` (1), `MetricSourceIntegrationTest` (1), `MetricSourceServiceTest` (5), `MetricSourceStateTest` (1) |
| 6 | `metric-reliability-adapter` | `jar` | `SUCCESS` | 5 | 0 / 0 / 0 | `ManagedScalingTargetGatewayTest` (1), `ReliabilityAdapterIntegrationTest` (1), `ReliabilityMonitorServiceTest` (2), `RestClientMetricSourceClientTest` (1) |
| 7 | `negative-test-campaign` | `jar` | `SUCCESS` | 5 | 0 / 0 / 0 | `NegativeTestCampaignTest` (5: NT-1..NT-5 deterministic policy & concurrency suite); `KubernetesNegativeCampaignIT` gated behind `-Dk8s.it=true` |
| **Total** | **7 modules** | — | **ALL SUCCESS** | **43** | **0 / 0 / 0** | Unit/policy NT-1..NT-5 artifacts generated in `experiments/negative-tests/unit/` |

> **Important Note on Integration Coverage:** All 43 reactor tests (unit + Spring Boot MockMvc/mock-Redis integration tests) pass cleanly. Live cluster test class `KubernetesNegativeCampaignIT` (`-Dk8s.it=true`) did **not** run because Docker Desktop / Kubernetes is currently stopped (see Sections 3–4 & Blockers).

---

## 2. Docker Image Status

### Current Live State (`2026-11-26T22:18+05:30`)
- **`com.docker.service` status:** `Stopped`
- **Docker Engine pipe:** `npipe:////./pipe/dockerDesktopLinuxEngine` unavailable (`The system cannot find the file specified`). Image builds, pushes, and node imports cannot run until Docker Desktop is started.

### Last Observed Pre-Stop Image Inventory (`2026-11-26T03:27+05:30`)

| Image | Docker ID | Docker Size | Node `ctr` (`k8s.io`) Digest | Age at Last Observation | Source Currency Assessment |
|---|---|---|---|---|---|
| `event-driven-workload/workload-producer:1.0` | `f01aab740eeb` | 434 MB | `sha256:f01aab74...` (135.6 MiB) | ~2 hours earlier | Java sources current; `Dockerfile` updated afterward to copy `negative-test-campaign/pom.xml` |
| `event-driven-workload/worker-service:1.0` | `0c184d22f380` | 428 MB | `sha256:0c184d22...` (133.0 MiB) | ~4 hours earlier | **STALE** — misses updated `JobIdempotencyService` / `RedisJobConsumer` atomic execution claim fix and updated `Dockerfile` |
| `event-driven-workload/metric-source:1.0` | `1c934937aeb2` | 434 MB | `sha256:1c934937...` (135.6 MiB) | ~2 hours earlier | Java sources current; `Dockerfile` updated afterward to copy `negative-test-campaign/pom.xml` |
| `event-driven-workload/metric-reliability-adapter:1.0` | `6e5b4f7c65e4` | 391 MB | `sha256:6e5b4f7c...` (116.2 MiB) | ~1 hour earlier | Java sources include Reliability Controller updates; `Dockerfile` updated afterward to copy `negative-test-campaign/pom.xml` |
| `redis:7-alpine` | `858f009f9709` | 57.3 MB | `sha256:858f009f...` (15.5 MiB) | Cached locally | Ready |

---

## 3. Kubernetes Cluster Status

- **Current Live State (`2026-11-26T22:17+05:30`):**
  - `kubectl config current-context` -> `docker-desktop`
  - API Server endpoint (`https://127.0.0.1:64779`) -> **Unreachable** (`dial tcp 127.0.0.1:64779: connectex: No connection could be made because the target machine actively refused it`).
- **Last Observed Pre-Stop Cluster State (`2026-11-26T03:27+05:30`):**
  - Node: `desktop-control-plane` (`Ready`, role `control-plane`, Kubernetes `v1.36.1`, container runtime `containerd://2.3.1`).
  - Namespaces present: `default`, `event-driven-workload`, `keda`, `kube-node-lease`, `kube-public`, `kube-system`, `local-path-storage`.

---

## 4. KEDA 2.21.0 Status

- **Current Live State (`2026-11-26T22:17+05:30`):** Unreachable while Docker Desktop Kubernetes API (`127.0.0.1:64779`) is down.
- **Last Observed Pre-Stop State (`2026-11-26T03:27+05:30` in namespace `keda`):**
  - Pods (`1/1 Running`):
    - `keda-operator-67f644ffd5-8nkln` (`ghcr.io/kedacore/keda:2.21.0`)
    - `keda-metrics-apiserver-54cb8564f9-zcrx4` (`ghcr.io/kedacore/keda-metrics-apiserver:2.21.0`)
    - `keda-admission-5ddb756ff5-cmsts` (`ghcr.io/kedacore/keda-admission-webhooks:2.21.0`)
  - Services: `keda-operator` (`9666/TCP,8080/TCP`), `keda-metrics-apiserver` (`443/TCP,8080/TCP`), `keda-admission-webhooks` (`443/TCP,8080/TCP`).
  - CRDs installed: `cloudeventsources.eventing.keda.sh`, `clustercloudeventsources.eventing.keda.sh`, `clustertriggerauthentications.keda.sh`, `scaledjobs.keda.sh`, `scaledobjects.keda.sh`, `triggerauthentications.keda.sh`.
  - Source repository `A:\KEDA-Installation\keda`: untouched (`git status -s` clean).

---

## 5. Current Application Pod & Service Status (`event-driven-workload`)

- **Current Live State (`2026-11-26T22:17+05:30`):** Unreachable (API server down).
- **Last Observed Pre-Stop State (`2026-11-26T03:27+05:30`):**
  - `pod/redis-865b779f4c-7w7bd` (`1/1 Running`, 0 restarts, IP `10.244.0.23`, `svc/redis:6379`)
  - `pod/workload-producer-85fbb744f7-wx47z` (`1/1 Running`, 0 restarts, IP `10.244.0.28`, `svc/workload-producer:8080`)
  - `pod/metric-source-95858f554-kq788` (`1/1 Running`, 0 restarts, IP `10.244.0.29`, `svc/metric-source:8080`)
  - `pod/worker-deployment-59bddcb59-cp2pf` (`1/1 Running`, 0 restarts, IP `10.244.0.30`, `svc/worker-service:8080`)
  - `pod/metric-reliability-adapter-855bbfd49c-ghnfz` (`1/1 Running`, 0 restarts, IP `10.244.0.31`, `svc/metric-reliability-adapter:8080`)
  - ConfigMap: `event-driven-workload-config` (`28` keys).

---

## 6. Current ScaledObject & HPA Configuration (`2026-11-26T03:27+05:30` Snapshot)

- **ScaledObject (`worker-scaledobject`, `generation: 4`):**
  - Target: `apps/v1.Deployment` `worker-deployment`
  - `minReplicaCount: 1`, `maxReplicaCount: 10`, `pollingInterval: 5`, `cooldownPeriod: 30`
  - `fallback`: `behavior: currentReplicasIfHigher`, `failureThreshold: 3`, `replicas: 2`
  - `advanced.restoreToOriginalReplicaCount: false`, `scaleDown.stabilizationWindowSeconds: 15`, policy `1 Pod / 10s`
  - `trigger`: `metrics-api` -> `http://metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080/api/v1/keda/queue-depth`, `format: json`, `valueLocation: effectiveQueueDepth`, `targetValue: "10"`, `activationTargetValue: "0"`, `timeout: "2s"`
  - Status Conditions: `Ready=True` (`ScaledObjectReady`), `Active=False` (`ScalerNotActive`), `Fallback=False` (`NoFallbackFound`), `Paused=False`, `HPAActive=True`, metric health `s0-metric-api-effectiveQueueDepth: Happy (numberOfFailures: 0)`.
- **HPA (`keda-hpa-worker-scaledobject`):**
  - `minReplicas: 1`, `maxReplicas: 10`, `currentReplicas: 1`, `desiredReplicas: 1`, `TARGETS: 0/10 (avg)`
  - External metric: `s0-metric-api-effectiveQueueDepth` (`AverageValue = "10"`, current `"0"`)
  - Conditions: `AbleToScale=True`, `ScalingActive=True` (`ValidMetricFound`), `ScalingLimited=True` (`TooFewReplicas`).

---

## 7. Manifest Discrepancies (`k8s/` vs `kubernetes/` vs Live Cluster vs `scripts/`)

### A. Duplicate & Conflicting Manifest Directories
Both `k8s/` (7 combined files) and `kubernetes/` (13 split files) target the same namespace (`event-driven-workload`) and identical object names:

| Component | `k8s/` File(s) | `kubernetes/` File(s) | Conflicts / Structural Differences |
|---|---|---|---|
| Namespace | `k8s/namespace.yaml` | `kubernetes/namespace.yaml` | Equivalent `event-driven-workload` namespace |
| Configuration | Inline `env:` on each Deployment | `kubernetes/configmap.yaml` (`event-driven-workload-config`) | `k8s/` defines no `ConfigMap`, omitting `METRIC_SOURCE_HEALTH_URL`, `REDIS_DLQ_KEY`, `WORKER_CONCURRENCY`, `JOB_TIMEOUT_MS`, `MAX_RETRIES`, `IDEMPOTENCY_TTL_SECONDS`, `SCHEDULING_ENABLED`, etc. |
| Redis | `k8s/redis.yaml` | `kubernetes/redis-deployment.yaml`, `redis-service.yaml` | `kubernetes/` adds explicit ConfigMap `REDIS_PORT` env ref and port naming |
| Producer | `k8s/workload-producer.yaml` | `kubernetes/producer-deployment.yaml`, `producer-service.yaml` | `k8s/` lacks `limits.cpu` (`memory: 512Mi` only) and `MAX_BATCH_SIZE` env |
| Metric Source | `k8s/metric-source.yaml` | `kubernetes/metric-source-deployment.yaml`, `metric-source-service.yaml` | `k8s/` lacks `limits.cpu` (`memory: 512Mi` only) |
| Worker | `k8s/worker.yaml` | `kubernetes/worker-deployment.yaml`, `worker-service.yaml` | `k8s/` lacks `limits.cpu` and worker tuning env vars (`WORKER_CONCURRENCY`, `JOB_TIMEOUT_MS`, `MAX_RETRIES`, `REDIS_DLQ_KEY`) |
| Reliability Adapter | `k8s/metric-reliability-adapter.yaml` | `kubernetes/metric-reliability-adapter-deployment.yaml`, `metric-reliability-adapter-service.yaml` | `k8s/` omits `METRIC_SOURCE_HEALTH_URL` and `limits.cpu` |
| KEDA Autoscaler | `k8s/keda-scaledobject.yaml` | `kubernetes/worker-scaledobject.yaml` | **Direct spec conflict** (see table below) |

### B. Live Cluster vs `kubernetes/` vs `k8s/` Policy Drift

| Parameter | Live Cluster (`worker-scaledobject` / HPA & ConfigMap) | `kubernetes/worker-scaledobject.yaml` | `kubernetes/configmap.yaml` | `k8s/keda-scaledobject.yaml` |
|---|---:|---:|---:|---:|
| `maxReplicaCount` / `MAX_REPLICAS` | **10** (ScaledObject/HPA) / **5** (`ConfigMap`) | **10** | **5** (MISMATCH!) | **5** (MISMATCH!) |
| `cooldownPeriod` | **30** | **30** | N/A | **15** (MISMATCH!) |
| `fallback.failureThreshold` / `FAILURE_THRESHOLD` | **3** (ScaledObject) / **2** (`ConfigMap`) | **3** | **2** (MISMATCH!) | **2** (MISMATCH!) |
| `fallback.replicas` | **2** | **2** | N/A | **1** (MISMATCH!) |

### C. PowerShell Scripts Inspection (`scripts/*.ps1`)

1. `scripts/deploy.ps1` **applies `k8s/*.yaml` instead of `kubernetes/*.yaml`**. Running it will fail to apply `kubernetes/configmap.yaml`, overwrite the `kubernetes/` ConfigMap-based deployments, and revert the live `ScaledObject` from `maxReplicaCount: 10, cooldownPeriod: 30, fallback.failureThreshold: 3, fallback.replicas: 2` back to `k8s/keda-scaledobject.yaml` (`5 / 15 / 2 / 1`).
2. `scripts/build-images.ps1` cleanly builds all 4 `:1.0` images and imports them plus `redis:7-alpine` into `desktop-control-plane` containerd, provided Docker Desktop and `desktop-control-plane` are running.
3. `scripts/run-load.ps1` (`localhost:8081`), `scripts/inject-failure.ps1` (`localhost:8082`, `localhost:8083`), and `scripts/recover.ps1` (`localhost:8082`, `localhost:8083`) assume active `kubectl port-forward` tunnels; they do not open tunnels themselves.
4. `scripts/verify-keda.ps1` and `scripts/cleanup.ps1` are safe (`cleanup.ps1` deletes `event-driven-workload` while preserving `keda`), subject to Kubernetes API availability.

---

## 8. Remaining Blockers Before System Testing

1. **Docker Desktop & Kubernetes Cluster Down (`CRITICAL`):** `com.docker.service` is stopped (`dockerDesktopLinuxEngine` missing and Kubernetes API `127.0.0.1:64779` refuses connections). Docker Desktop must be started and `desktop-control-plane`, `keda`, and `event-driven-workload` pods confirmed `Ready`.
2. **Stale `worker-service:1.0` Container Image & Pod (`CRITICAL FOR NT-4`):** The `worker-service` source was hardened (`JobIdempotencyService` atomic `inFlight` + `SETNX` completion lock, `RedisJobConsumer` release/uniqueness handling), but the `:1.0` Docker image (`sha256:0c184d22...`) was built before those edits and must be rebuilt, imported into `desktop-control-plane`, and rolled out before running live NT-4 tests.
3. **ConfigMap vs `ScaledObject` Policy Mismatch (`CRITICAL FOR SCALING CONSISTENCY`):** `kubernetes/configmap.yaml` sets `MAX_REPLICAS="5"` and `FAILURE_THRESHOLD="2"`, whereas `kubernetes/worker-scaledobject.yaml` (and live `ScaledObject`) sets `maxReplicaCount: 10`, `cooldownPeriod: 30`, `fallback.failureThreshold: 3`, `fallback.replicas: 2`. Both files (and `k8s/` or removal of duplicate `k8s/`) must agree before system/negative testing.
4. **`scripts/deploy.ps1` Points to Deprecated `k8s/` Directory (`HIGH`):** `scripts/deploy.ps1` deploys `k8s/*.yaml` instead of `kubernetes/*.yaml`, which would overwrite the ConfigMap architecture and live `ScaledObject` spec.
5. **Live Kubernetes Negative Test Suite Not Yet Executed (`HIGH`):** `KubernetesNegativeCampaignIT` (`mvn -o -pl negative-test-campaign test -Dtest=KubernetesNegativeCampaignIT -Dk8s.it=true`) has not yet been executed against the live cluster and must be run once Blockers 1–4 are resolved.
