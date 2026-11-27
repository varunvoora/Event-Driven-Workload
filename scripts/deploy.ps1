$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir
try {
    kubectl config use-context docker-desktop
    Write-Host "[DEPLOY] Verifying KEDA 2.21.0 in namespace keda..." -ForegroundColor Cyan
    kubectl get pods -n keda

    Write-Host "[DEPLOY] Applying authoritative manifests from kubernetes/..." -ForegroundColor Cyan
    $manifests = @(
        "kubernetes/namespace.yaml",
        "kubernetes/configmap.yaml",
        "kubernetes/redis-deployment.yaml",
        "kubernetes/redis-service.yaml",
        "kubernetes/producer-deployment.yaml",
        "kubernetes/producer-service.yaml",
        "kubernetes/metric-source-deployment.yaml",
        "kubernetes/metric-source-service.yaml",
        "kubernetes/worker-deployment.yaml",
        "kubernetes/worker-service.yaml",
        "kubernetes/metric-reliability-adapter-deployment.yaml",
        "kubernetes/metric-reliability-adapter-service.yaml",
        "kubernetes/dashboard-rbac.yaml",
        "kubernetes/dashboard-deployment.yaml",
        "kubernetes/dashboard-service.yaml",
        "kubernetes/worker-scaledobject.yaml"
    )
    foreach ($file in $manifests) {
        kubectl apply -f $file
        if ($LASTEXITCODE -ne 0) {
            throw "Failed applying $file"
        }
    }

    Write-Host "[DEPLOY] Waiting for deployments to become ready..." -ForegroundColor Cyan
    $deployments = @("redis", "workload-producer", "metric-source", "worker-deployment", "metric-reliability-adapter", "workload-dashboard")
    foreach ($dep in $deployments) {
        kubectl rollout status "deployment/$dep" -n event-driven-workload --timeout=240s
        if ($LASTEXITCODE -ne 0) {
            throw "Rollout failed or timed out for deployment/$dep"
        }
    }

    kubectl get pods -n event-driven-workload -o wide
    kubectl get scaledobject -n event-driven-workload
    kubectl get hpa -n event-driven-workload
} finally {
    Pop-Location
}
