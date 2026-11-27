$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir
try {
    Write-Host "[BUILD] Building Event-Driven Workload Docker images..." -ForegroundColor Cyan
    $images = @(
        @{ Name = "event-driven-workload/workload-producer:1.0"; Dockerfile = "workload-producer/Dockerfile"; Context = "." },
        @{ Name = "event-driven-workload/worker-service:1.0"; Dockerfile = "worker-service/Dockerfile"; Context = "." },
        @{ Name = "event-driven-workload/metric-source:1.0"; Dockerfile = "metric-source/Dockerfile"; Context = "." },
        @{ Name = "event-driven-workload/metric-reliability-adapter:1.0"; Dockerfile = "metric-reliability-adapter/Dockerfile"; Context = "." },
        @{ Name = "event-driven-workload/dashboard:1.0"; Dockerfile = "dashboard/Dockerfile"; Context = "dashboard" }
    )

    foreach ($img in $images) {
        docker build -f $img.Dockerfile -t $img.Name $img.Context
        if ($LASTEXITCODE -ne 0) {
            throw "Docker build failed for $($img.Name)"
        }
    }

    $nodeRunning = docker ps --filter "name=^desktop-control-plane$" --filter "status=running" -q
    if ($nodeRunning) {
        Write-Host "[BUILD] Importing built images + redis:7-alpine into desktop-control-plane containerd..." -ForegroundColor Cyan
        $tarPath = Join-Path $env:TEMP "edw-one.tar"
        $allImages = @("redis:7-alpine") + ($images | ForEach-Object { $_.Name })
        foreach ($imgName in $allImages) {
            Write-Host "[BUILD] Loading $imgName into cluster node..." -ForegroundColor Cyan
            docker save -o $tarPath $imgName
            if ($LASTEXITCODE -ne 0) { throw "Failed to save $imgName" }
            docker cp $tarPath desktop-control-plane:/edw-one.tar
            if ($LASTEXITCODE -ne 0) { throw "Failed to copy $imgName into desktop-control-plane" }
            docker exec desktop-control-plane ctr -n k8s.io images import /edw-one.tar
            if ($LASTEXITCODE -ne 0) { throw "Failed to import $imgName into desktop-control-plane" }
            docker exec desktop-control-plane rm -f /edw-one.tar
            Remove-Item -Path $tarPath -Force -ErrorAction SilentlyContinue
        }
    }

    Write-Host "[BUILD] Built images:" -ForegroundColor Green
    docker images | Select-String "event-driven-workload"
} finally {
    Pop-Location
}
