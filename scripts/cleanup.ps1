$ErrorActionPreference = "Stop"

Write-Host "[CLEANUP] Deleting namespace event-driven-workload (preserving keda namespace)..." -ForegroundColor Yellow
kubectl delete namespace event-driven-workload --ignore-not-found=true
Write-Host "[CLEANUP] Done." -ForegroundColor Green
