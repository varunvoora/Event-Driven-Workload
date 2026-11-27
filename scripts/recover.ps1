param(
    [string]$MetricSourceUrl = "http://localhost:8082",
    [string]$AdapterUrl = "http://localhost:8083"
)

$ErrorActionPreference = "Stop"

Write-Host "[RECOVER] Resetting all faults on metric-source..." -ForegroundColor Green
Invoke-RestMethod -Method Post -Uri "$MetricSourceUrl/failure/reset" | ConvertTo-Json

Start-Sleep -Seconds 5
Write-Host "[RECOVER] Adapter status:" -ForegroundColor Cyan
Invoke-RestMethod -Method Get -Uri "$AdapterUrl/status" | ConvertTo-Json -Depth 4
kubectl get scaledobject -n event-driven-workload
kubectl get deployment worker-deployment -n event-driven-workload
