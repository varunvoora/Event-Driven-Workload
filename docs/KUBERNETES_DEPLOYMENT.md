# Kubernetes Deployment Guide — Event-Driven Workload

This guide explains how to deploy **Event-Driven Workload** on the local **Docker Desktop Kubernetes** cluster using the already-installed **KEDA `2.21.0`** operator (do not install another KEDA release).

## 1. Prerequisites Verification

Confirm Docker Desktop Kubernetes (`docker-desktop`) and KEDA `2.21.0` are running:

```powershell
kubectl config use-context docker-desktop
kubectl get nodes
kubectl get pods -n keda
kubectl get crd scaledobjects.keda.sh
```

Expected KEDA pods in namespace `keda`:
- `keda-operator-*` (`ghcr.io/kedacore/keda:2.21.0`)
- `keda-metrics-apiserver-*` (`ghcr.io/kedacore/keda-metrics-apiserver:2.21.0`)
- `keda-admission-*` (`ghcr.io/kedacore/keda-admission-webhooks:2.21.0`)

## 2. Manifests Layout (`kubernetes/`)

| File | Resource | Purpose |
|---|---|---|
| `namespace.yaml` | `Namespace` | Creates `event-driven-workload` |
| `configmap.yaml` | `ConfigMap` | Shared Redis, worker, metric-source, and reliability policy env config |
| `redis-deployment.yaml` | `Deployment` | Redis 7 (`redis:7-alpine`) queue backend with `redis-cli ping` probes |
| `redis-service.yaml` | `Service` | ClusterIP service `redis:6379` |
| `producer-deployment.yaml` | `Deployment` | `workload-producer` (`event-driven-workload/workload-producer:1.0`) |
| `producer-service.yaml` | `Service` | ClusterIP service `workload-producer:8080` |
| `metric-source-deployment.yaml` | `Deployment` | `metric-source` (`event-driven-workload/metric-source:1.0`) |
| `metric-source-service.yaml` | `Service` | ClusterIP service `metric-source:8080` |
| `worker-deployment.yaml` | `Deployment` | `worker-deployment` (`event-driven-workload/worker-service:1.0`) |
| `worker-service.yaml` | `Service` | ClusterIP service `worker-service:8080` |
| `metric-reliability-adapter-deployment.yaml` | `Deployment` | `metric-reliability-adapter` (`event-driven-workload/metric-reliability-adapter:1.0`) |
| `metric-reliability-adapter-service.yaml` | `Service` | ClusterIP service `metric-reliability-adapter:8080` |
| `worker-scaledobject.yaml` | `ScaledObject` | KEDA `2.21.0` `metrics-api` autoscaler + `spec.fallback` protection for `worker-deployment` |

All local images use `imagePullPolicy: IfNotPresent` so Docker Desktop Kubernetes uses locally built/imported `:1.0` images without attempting external registry pulls.

## 3. Build Local Images (When Source Changes)

```powershell
.\scripts\build-images.ps1
```

If Docker Desktop Kubernetes uses a containerd control-plane container (`desktop-control-plane`), `build-images.ps1` builds the four `:1.0` images and imports them plus `redis:7-alpine` into `k8s.io` containerd.

## 4. Validate Manifests Before Applying

Run client-side and server-side dry-run validation against every manifest in `kubernetes/`:

```powershell
Get-ChildItem kubernetes\*.yaml | ForEach-Object {
    kubectl apply --dry-run=server -f $_.FullName
    if ($LASTEXITCODE -ne 0) { throw "Validation failed for $($_.Name)" }
}
```

> Apply `namespace.yaml` and `configmap.yaml` before validating namespaced resources with `--dry-run=server` on a brand-new cluster so the target namespace and ConfigMap keys resolve cleanly.

## 5. Apply Manifests in Dependency Order

```powershell
kubectl apply -f kubernetes/namespace.yaml
kubectl apply -f kubernetes/configmap.yaml
kubectl apply -f kubernetes/redis-deployment.yaml
kubectl apply -f kubernetes/redis-service.yaml
kubectl apply -f kubernetes/producer-deployment.yaml
kubectl apply -f kubernetes/producer-service.yaml
kubectl apply -f kubernetes/metric-source-deployment.yaml
kubectl apply -f kubernetes/metric-source-service.yaml
kubectl apply -f kubernetes/worker-deployment.yaml
kubectl apply -f kubernetes/worker-service.yaml
kubectl apply -f kubernetes/metric-reliability-adapter-deployment.yaml
kubectl apply -f kubernetes/metric-reliability-adapter-service.yaml
kubectl apply -f kubernetes/worker-scaledobject.yaml
```

Wait for all deployments to become ready:

```powershell
foreach ($dep in @("redis", "workload-producer", "metric-source", "worker-deployment", "metric-reliability-adapter")) {
    kubectl rollout status "deployment/$dep" -n event-driven-workload --timeout=180s
}
```

## 6. Verify Deployments, Services, Probes, and KEDA

```powershell
kubectl get all,configmap,scaledobject,hpa -n event-driven-workload
kubectl describe scaledobject worker-scaledobject -n event-driven-workload
```

Check service endpoints via port-forwarding:

```powershell
kubectl port-forward -n event-driven-workload svc/workload-producer 8081:8080
kubectl port-forward -n event-driven-workload svc/metric-source 8082:8080
kubectl port-forward -n event-driven-workload svc/metric-reliability-adapter 8083:8080
kubectl port-forward -n event-driven-workload svc/worker-service 8084:8080
```

Then test APIs:
- `GET http://localhost:8081/health` (Producer health)
- `POST http://localhost:8081/api/jobs/batch` (`{"count":30,"payload":"demo"}`)
- `GET http://localhost:8082/api/v1/stats` (Metric source queue depth)
- `POST http://localhost:8082/api/fault/enable` / `POST http://localhost:8082/api/fault/disable` (Inject/clear HTTP 503 failure)
- `GET http://localhost:8083/api/reliability/status` (Reliability controller mode, observed/desired replicas, reconciliation status)
- `GET http://localhost:8084/health` / `GET http://localhost:8084/api/workers/stats` (Worker statistics)
