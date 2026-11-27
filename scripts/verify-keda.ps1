$ErrorActionPreference = "Stop"

Write-Host "=== KEDA Pods ===" -ForegroundColor Cyan
kubectl get pods -n keda

Write-Host "=== Application Pods ===" -ForegroundColor Cyan
kubectl get pods -n event-driven-workload -o wide

Write-Host "=== ScaledObject ===" -ForegroundColor Cyan
kubectl get scaledobject -n event-driven-workload -o wide
kubectl describe scaledobject worker-scaledobject -n event-driven-workload

Write-Host "=== HPA ===" -ForegroundColor Cyan
kubectl get hpa -n event-driven-workload
