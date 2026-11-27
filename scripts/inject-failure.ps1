param(
    [ValidateSet("503", "latency", "stale", "false-zero", "malformed")]
    [string]$Mode = "503",
    [int]$LatencyMs = 4000,
    [int]$StaleAgeSeconds = 60,
    [string]$MetricSourceUrl = "http://localhost:8082",
    [string]$AdapterUrl = "http://localhost:8083"
)

$ErrorActionPreference = "Stop"

switch ($Mode) {
    "503" {
        Write-Host "[FAULT] Enabling HTTP 503 failure injection..." -ForegroundColor Yellow
        Invoke-RestMethod -Method Post -Uri "$MetricSourceUrl/api/fault/enable" | ConvertTo-Json
    }
    "latency" {
        Write-Host "[FAULT] Enabling ${LatencyMs}ms artificial latency..." -ForegroundColor Yellow
        $body = @{ latencyMs = $LatencyMs } | ConvertTo-Json
        Invoke-RestMethod -Method Post -Uri "$MetricSourceUrl/failure/latency" -ContentType "application/json" -Body $body | ConvertTo-Json
    }
    "stale" {
        Write-Host "[FAULT] Enabling stale metric simulation (${StaleAgeSeconds}s old)..." -ForegroundColor Yellow
        $body = @{ staleAgeSeconds = $StaleAgeSeconds } | ConvertTo-Json
        Invoke-RestMethod -Method Post -Uri "$MetricSourceUrl/failure/stale/enable" -ContentType "application/json" -Body $body | ConvertTo-Json
    }
    "false-zero" {
        Write-Host "[FAULT] Enabling false-zero metric simulation..." -ForegroundColor Yellow
        Invoke-RestMethod -Method Post -Uri "$MetricSourceUrl/failure/false-zero/enable" | ConvertTo-Json
    }
    "malformed" {
        Write-Host "[FAULT] Enabling malformed metric JSON simulation..." -ForegroundColor Yellow
        Invoke-RestMethod -Method Post -Uri "$MetricSourceUrl/failure/malformed/enable" | ConvertTo-Json
    }
}

Start-Sleep -Seconds 6
Write-Host "[FAULT] Adapter status:" -ForegroundColor Cyan
Invoke-RestMethod -Method Get -Uri "$AdapterUrl/api/reliability/status" | ConvertTo-Json -Depth 4
kubectl get scaledobject -n event-driven-workload
kubectl get deployment worker-deployment -n event-driven-workload
