# Operating Guide — Build, Deploy, Monitor & Cleanup

---

## 1. Prerequisites & Environment Variables

- **OS:** Windows 11/10 with PowerShell and Docker Desktop (`4.100.1+`, Linux containers + Kubernetes enabled on `docker-desktop`).
- **Java:** JDK `21.0.2` at `C:\Program Files\Java\jdk-21`
- **Maven:** Apache Maven `3.9.16` at `C:\apache-maven-3.9.16`
- **KEDA:** `2.21.0` pre-installed in namespace `keda` (do not reinstall a duplicate KEDA release).

Always export `JAVA_HOME` in a new PowerShell window before running Maven:
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
```

## 2. Maven Build & Image Packaging

```powershell
# Compile and run unit tests offline across all 8 Maven modules
cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o test"

# Build ':1.0' Docker images & import into desktop-control-plane containerd
.\scripts\build-images.ps1
```

## 3. Kubernetes Deployment & Verification

```powershell
# Deploy namespace, ConfigMap, Services, Deployments, and ScaledObject from kubernetes/
.\scripts\deploy.ps1

# Verify KEDA 2.21.0 operator, ScaledObject, and HPA health
.\scripts\verify-keda.ps1
```

Manual check commands:
```powershell
kubectl get deploy,svc,pods,scaledobject,hpa -n event-driven-workload
kubectl get pods -n keda
```

## 4. Submitting Workload & Observing Live Telemetry

1. Open local port-forwards when invoking HTTP APIs from host PowerShell:
   ```powershell
   kubectl port-forward -n event-driven-workload svc/workload-producer 8081:8080
   kubectl port-forward -n event-driven-workload svc/metric-source 8082:8080
   kubectl port-forward -n event-driven-workload svc/metric-reliability-adapter 8083:8080
   kubectl port-forward -n event-driven-workload svc/worker-service 8084:8080
   ```
2. Enqueue workload (`40` jobs):
   ```powershell
   .\scripts\run-load.ps1 -Count 40 -ProducerUrl http://localhost:8081 -SleepMs 2500
   ```
3. Inspect live endpoints & logs:
   - Producer stats: `GET http://localhost:8081/api/jobs/stats`
   - Worker stats: `GET http://localhost:8084/api/worker/stats`
   - Adapter status & audit transitions: `GET http://localhost:8083/api/reliability/status` and `/api/reliability/transitions`
   - Pod logs: `kubectl logs -n event-driven-workload deploy/metric-reliability-adapter --tail=30`
   - Container CPU/Memory: `docker exec desktop-control-plane crictl stats`

## 5. Teardown / Cleanup

```powershell
.\scripts\cleanup.ps1
```
*(Or reset queue/fault state between tests without undeploying: `Invoke-RestMethod -Method Post http://localhost:8082/api/fault/reset` and `kubectl exec -n event-driven-workload deploy/redis -- redis-cli FLUSHDB`.)*
