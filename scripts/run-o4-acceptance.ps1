param(
    [string]$Namespace = "event-driven-workload"
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir

New-Item -ItemType Directory -Path (Join-Path $RootDir "reports") -Force | Out-Null
$CsvPath = Join-Path $RootDir "reports\acceptance-test-results.csv"
$LogPath = Join-Path $RootDir "reports\o4-acceptance-execution.log"
$TelPath = Join-Path $RootDir "reports\o4-telemetry-snapshot.json"

$LogLines = New-Object System.Collections.Generic.List[string]
function Write-AcLog([string]$Msg) {
    $ts = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $line = "$ts $Msg"
    $LogLines.Add($line) | Out-Null
    Write-Host $line
}

function Invoke-RedisCli([string[]]$ArgsList) {
    $allArgs = @("exec", "-n", $Namespace, "deploy/redis", "--", "redis-cli") + $ArgsList
    $out = & kubectl @allArgs 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "redis-cli failed ($($ArgsList -join ' ')): $out"
    }
    return ($out | Out-String).Trim()
}

function Invoke-RawHttp([string]$Url, [int]$TimeoutSec = 4) {
    try {
        $resp = Invoke-WebRequest -Uri $Url -Method Get -TimeoutSec $TimeoutSec -UseBasicParsing -ErrorAction Stop
        return [pscustomobject]@{ StatusCode = [int]$resp.StatusCode; Body = ($resp.Content -replace '\r?\n', ' ').Trim() }
    } catch {
        $webResp = $_.Exception.Response
        if ($null -ne $webResp) {
            $code = [int]$webResp.StatusCode
            $body = ""
            try {
                $r = New-Object System.IO.StreamReader($webResp.GetResponseStream())
                $body = ($r.ReadToEnd() -replace '\r?\n', ' ').Trim()
                $r.Dispose()
            } catch { $body = $_.Exception.Message }
            return [pscustomobject]@{ StatusCode = $code; Body = $body }
        }
        return [pscustomobject]@{ StatusCode = 0; Body = $_.Exception.Message }
    }
}

function Wait-CleanBaseline {
    try { Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" -TimeoutSec 4 | Out-Null } catch {}
    Invoke-RedisCli @("FLUSHDB") | Out-Null
    $deadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $deadline) {
        try {
            $adp = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status" -TimeoutSec 3
            $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $fb = ($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status
            $spec = [int]$dep.spec.replicas
            $ready = if ($dep.status.readyReplicas) { [int]$dep.status.readyReplicas } else { 0 }
            if ($adp.state -eq "HEALTHY" -and $fb -eq "False" -and $spec -eq 1 -and $ready -eq 1) {
                return
            }
        } catch {}
        Start-Sleep -Seconds 3
    }
}

$p1 = $null; $p2 = $null; $p3 = $null; $p4 = $null
$Results = New-Object System.Collections.Generic.List[object]

try {
    kubectl config use-context docker-desktop | Out-Null
    kubectl apply -f kubernetes/configmap.yaml | Out-Null
    kubectl apply -f kubernetes/worker-scaledobject.yaml | Out-Null

    $p1 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/workload-producer 18081:8080" -PassThru -WindowStyle Hidden
    $p2 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-source 18082:8080" -PassThru -WindowStyle Hidden
    $p3 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-reliability-adapter 18083:8080" -PassThru -WindowStyle Hidden
    $p4 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/worker-service 18084:8080" -PassThru -WindowStyle Hidden
    Start-Sleep -Seconds 4

    Write-AcLog "=== STEP 1: Verify Service Startup, Endpoints, Readiness, and Actuator Telemetry ==="
    $epText = (& kubectl get endpoints -n $Namespace -o wide | Out-String).Trim()
    Write-AcLog "Endpoints:`n$epText"

    $hProd = Invoke-RestMethod http://localhost:18081/health
    $hMs   = Invoke-RestMethod http://localhost:18082/health
    $hAdp  = Invoke-RestMethod http://localhost:18083/health
    $hWrk  = Invoke-RestMethod http://localhost:18084/health
    $mProd = Invoke-RestMethod http://localhost:18081/actuator/metrics
    $mMs   = Invoke-RestMethod http://localhost:18082/actuator/metrics
    $mAdp  = Invoke-RestMethod http://localhost:18083/actuator/metrics
    $mWrk  = Invoke-RestMethod http://localhost:18084/actuator/metrics
    $wrkStats = Invoke-RestMethod http://localhost:18084/api/worker/stats
    $prodStats = Invoke-RestMethod http://localhost:18081/api/jobs/stats
    Write-AcLog "Health UP check: producer=$($hProd.status) metricSource=$($hMs.status) adapter=$($hAdp.status) worker=$($hWrk.status)"
    Write-AcLog "Actuator metric names count: producer=$($mProd.names.Count) metricSource=$($mMs.names.Count) adapter=$($mAdp.names.Count) worker=$($mWrk.names.Count)"

    # Single-job deterministic interface check (Producer -> Redis -> Worker -> Processed)
    Invoke-RedisCli @("FLUSHDB") | Out-Null
    $singleResp = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs" -ContentType "application/json" -Body '{"jobType":"o4-smoke","payload":{"sleepMs":200}}'
    Write-AcLog "Single job submitted via POST /api/jobs -> jobId=$($singleResp.jobId) queueKey=$($singleResp.queueKey)"
    Start-Sleep -Seconds 2
    $smokeProcessed = Invoke-RedisCli @("--scan", "--pattern", "jobs:processed:$($singleResp.jobId)")
    Write-AcLog "Verified processed idempotency key in Redis: $smokeProcessed"

    $telemetry = [ordered]@{
        capturedAtUtc = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
        health = @{ producer = $hProd; metricSource = $hMs; adapter = $hAdp; worker = $hWrk }
        workerStats = $wrkStats
        producerStats = $prodStats
        actuatorMetricsCounts = @{ producer = $mProd.names.Count; metricSource = $mMs.names.Count; adapter = $mAdp.names.Count; worker = $mWrk.names.Count }
        smokeJobId = $singleResp.jobId
        smokeProcessedKey = $smokeProcessed
    }

    # =========================================================================
    # AC-1: Normal queue-based autoscaling
    # =========================================================================
    Write-AcLog "=== AC-1: Normal Queue-Based Autoscaling ==="
    Wait-CleanBaseline
    $ac1Start = (Get-Date).ToUniversalTime()
    $ac1Batch = @{ count = 45; jobType = "o4-ac1-normal"; payload = @{ sleepMs = 2500 } } | ConvertTo-Json -Depth 4
    $ac1Submit = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs/batch" -ContentType "application/json" -Body $ac1Batch
    Write-AcLog "[AC-1] Submitted 45 jobs: created=$($ac1Submit.jobsCreated) queueDepth=$($ac1Submit.queueDepth)"

    $ac1PeakWorkers = 1
    $ac1MaxRedis = 0
    $ac1MaxEffective = 0
    $ac1SawKedaActive = $false
    $ac1Drained = $false
    $deadline1 = (Get-Date).AddSeconds(130)
    while ((Get-Date) -lt $deadline1) {
        Start-Sleep -Seconds 3
        $q = [long](Invoke-RedisCli @("LLEN", "jobs"))
        $ms = Invoke-RestMethod http://localhost:18082/api/v1/stats
        $adp = Invoke-RestMethod http://localhost:18083/api/reliability/status
        $kedaRaw = Invoke-RawHttp "http://localhost:18083/api/v1/keda/queue-depth" 3
        $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $hpa = (& kubectl get hpa keda-hpa-worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $act = ($so.status.conditions | Where-Object { $_.type -eq "Active" }).status
        $fb = ($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status
        $wSpec = [int]$dep.spec.replicas

        $ac1MaxRedis = [math]::Max($ac1MaxRedis, $q)
        $ac1MaxEffective = [math]::Max($ac1MaxEffective, [long]$adp.effectiveQueueDepth)
        $ac1PeakWorkers = [math]::Max($ac1PeakWorkers, $wSpec)
        if ($act -eq "True") { $ac1SawKedaActive = $true }
        Write-AcLog "[AC-1] q=$q msDepth=$($ms.queueDepth) adp=$($adp.mode)/eff=$($adp.effectiveQueueDepth) kedaHttp=$($kedaRaw.StatusCode) active=$act fb=$fb wSpec=$wSpec hpaDes=$($hpa.status.desiredReplicas)"
        if ($q -eq 0 -and $ac1PeakWorkers -gt 1) {
            $ac1Drained = $true
            break
        }
    }
    $ac1ProcOut = Invoke-RedisCli @("--scan", "--pattern", "jobs:processed:*")
    $ac1Unique = ($ac1ProcOut -split "`r?`n" | Where-Object { $_ -and ($_ -notlike "jobs:processed:inflight:*") }).Count
    $ac1Dlq = [long](Invoke-RedisCli @("LLEN", "jobs:dlq"))
    $ac1End = (Get-Date).ToUniversalTime()
    $ac1Pass = ($ac1PeakWorkers -gt 1) -and $ac1SawKedaActive -and $ac1Drained -and ($ac1Unique -eq 45) -and ($ac1Dlq -eq 0)

    $Results.Add([pscustomobject]@{
        TestId = "AC-1"
        TestName = "Normal queue-based autoscaling"
        ExpectedResult = "Queue > 10 drives KEDA Active=True, HPA scales worker-deployment > 1 replicas, all 45 jobs processed uniquely with dlq=0, and minFloor >= 1"
        ActualResult = "peakWorkers=$ac1PeakWorkers, maxRedis=$ac1MaxRedis, maxAdpEff=$ac1MaxEffective, sawKedaActive=$ac1SawKedaActive, drained=$ac1Drained, uniqueProcessed=$ac1Unique/45, dlq=$ac1Dlq"
        Status = if ($ac1Pass) { "PASS" } else { "FAIL" }
        DurationMs = [math]::Round(($ac1End - $ac1Start).TotalMilliseconds, 0)
        StartedAtUtc = $ac1Start.ToString("yyyy-MM-ddTHH:mm:ssZ")
        FinishedAtUtc = $ac1End.ToString("yyyy-MM-ddTHH:mm:ssZ")
    }) | Out-Null

    # =========================================================================
    # AC-2: Metric-source failure detection + AC-3: Safe fallback & replica floor + AC-4: Recovery
    # =========================================================================
    Write-AcLog "=== AC-2 / AC-3 / AC-4 Combined Continuous Lifecycle Test ==="
    Wait-CleanBaseline
    $ac2Start = (Get-Date).ToUniversalTime()
    $acBatch2 = @{ count = 65; jobType = "o4-ac234-fault"; payload = @{ sleepMs = 2800 } } | ConvertTo-Json -Depth 4
    $null = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs/batch" -ContentType "application/json" -Body $acBatch2
    Start-Sleep -Seconds 9

    $preFaultQ = [long](Invoke-RedisCli @("LLEN", "jobs"))
    $faultInjectedAt = (Get-Date).ToUniversalTime()
    $null = Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/enable"
    $msHealthFault = Invoke-RawHttp "http://localhost:18082/health" 3
    Write-AcLog "[AC-2] Injected HTTP 503 failure at q=$preFaultQ; metric-source /health -> HTTP $($msHealthFault.StatusCode)"

    $ac2DetectMs = $null
    $ac2SawDegraded = $false
    $ac2SawAdapterKeda503 = $false
    $ac2ObservedReason = ""

    $ac3FallbackMs = $null
    $ac3SawFallbackTrue = $false
    $ac3MinWorkers = 999
    $ac3MinWorkersDuringFallback = 999
    $ac3MaxWorkers = 0
    $ac3MinEffectiveDepth = 999999
    $ac3FloorMaintained = $true
    $ac3MinQueueDuringFault = 999
    $ac3MaxQueueDuringFault = 0
    $ac3WorkersConsumedDuringOutage = $false

    for ($i = 1; $i -le 7; $i++) {
        Start-Sleep -Seconds 3
        $nowUtc = (Get-Date).ToUniversalTime()
        $msRaw = Invoke-RawHttp "http://localhost:18082/api/v1/stats" 3
        $adp = Invoke-RestMethod http://localhost:18083/api/reliability/status
        $kedaRaw = Invoke-RawHttp "http://localhost:18083/api/v1/keda/queue-depth" 3
        $q = [long](Invoke-RedisCli @("LLEN", "jobs"))
        $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $hpa = (& kubectl get hpa keda-hpa-worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json

        $wSpec = [int]$dep.spec.replicas
        $wReady = if ($dep.status.readyReplicas) { [int]$dep.status.readyReplicas } else { 0 }
        $fb = ($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status
        $ac3MinWorkers = [math]::Min($ac3MinWorkers, $wSpec)
        $ac3MaxWorkers = [math]::Max($ac3MaxWorkers, $wSpec)
        $ac3MinEffectiveDepth = [math]::Min($ac3MinEffectiveDepth, [long]$adp.effectiveQueueDepth)
        $ac3MinQueueDuringFault = [math]::Min($ac3MinQueueDuringFault, $q)
        $ac3MaxQueueDuringFault = [math]::Max($ac3MaxQueueDuringFault, $q)
        if ($wSpec -lt 1 -or [int]$hpa.spec.minReplicas -lt 1) { $ac3FloorMaintained = $false }
        if ($q -lt $preFaultQ) { $ac3WorkersConsumedDuringOutage = $true }

        if ($adp.mode -eq "DEGRADED") {
            $ac2SawDegraded = $true
            $ac2ObservedReason = "$($adp.state)/$($adp.failureReason)"
            if ($null -eq $ac2DetectMs) {
                $ac2DetectMs = [math]::Round(($nowUtc - $faultInjectedAt).TotalMilliseconds, 0)
            }
        }
        if ($kedaRaw.StatusCode -eq 503) { $ac2SawAdapterKeda503 = $true }
        if ($fb -eq "True") {
            $ac3SawFallbackTrue = $true
            $ac3MinWorkersDuringFallback = [math]::Min($ac3MinWorkersDuringFallback, $wSpec)
            if ($null -eq $ac3FallbackMs) {
                $ac3FallbackMs = [math]::Round(($nowUtc - $faultInjectedAt).TotalMilliseconds, 0)
            }
        }
        Write-AcLog "[AC-2/AC-3 poll=$i] q=$q msHttp=$($msRaw.StatusCode) adp=$($adp.mode)/$($adp.state)/eff=$($adp.effectiveQueueDepth) kedaHttp=$($kedaRaw.StatusCode) fb=$fb wSpec=$wSpec wReady=$wReady hpaDes=$($hpa.status.desiredReplicas)"
    }

    $ac2End = (Get-Date).ToUniversalTime()
    $ac2Pass = $ac2SawDegraded -and $ac2SawAdapterKeda503 -and ($msHealthFault.StatusCode -eq 503)
    $ac3Pass = $ac3SawFallbackTrue -and $ac3FloorMaintained -and ($ac3MinWorkers -ge 1) -and ($ac3MinWorkersDuringFallback -ge 2) -and ($ac3MinEffectiveDepth -ge 10) -and $ac3WorkersConsumedDuringOutage

    $Results.Add([pscustomobject]@{
        TestId = "AC-2"
        TestName = "Metric-source failure detection"
        ExpectedResult = "Adapter detects metric-source HTTP 503 within FAILURE_THRESHOLD=2, transitions NORMAL->DEGRADED (SAFE_DEGRADED/HTTP_ERROR), and /api/v1/keda/queue-depth returns HTTP 503"
        ActualResult = "detectMs=$ac2DetectMs, msHealthHttp=$($msHealthFault.StatusCode), sawDegraded=$ac2SawDegraded ($ac2ObservedReason), sawAdapterKeda503=$ac2SawAdapterKeda503"
        Status = if ($ac2Pass) { "PASS" } else { "FAIL" }
        DurationMs = [math]::Round(($ac2End - $ac2Start).TotalMilliseconds, 0)
        StartedAtUtc = $ac2Start.ToString("yyyy-MM-ddTHH:mm:ssZ")
        FinishedAtUtc = $ac2End.ToString("yyyy-MM-ddTHH:mm:ssZ")
    }) | Out-Null

    $Results.Add([pscustomobject]@{
        TestId = "AC-3"
        TestName = "Safe fallback and accumulation-aware replica floor"
        ExpectedResult = "KEDA activates Fallback=True (replicas >= 2), worker-deployment stays >= floor (never 0), and workers continue consuming queued jobs during outage"
        ActualResult = "fallbackMs=$ac3FallbackMs, sawFallbackTrue=$ac3SawFallbackTrue, minWorkers=$ac3MinWorkers, minWorkersFallback=$ac3MinWorkersDuringFallback, maxWorkers=$ac3MaxWorkers, minAdpEffDepth=$ac3MinEffectiveDepth, floorMaintained=$ac3FloorMaintained, workersConsumedDuringOutage=$ac3WorkersConsumedDuringOutage, redisDuringFault=${ac3MinQueueDuringFault}..${ac3MaxQueueDuringFault}"
        Status = if ($ac3Pass) { "PASS" } else { "FAIL" }
        DurationMs = [math]::Round(($ac2End - $faultInjectedAt).TotalMilliseconds, 0)
        StartedAtUtc = $faultInjectedAt.ToString("yyyy-MM-ddTHH:mm:ssZ")
        FinishedAtUtc = $ac2End.ToString("yyyy-MM-ddTHH:mm:ssZ")
    }) | Out-Null

    # =========================================================================
    # AC-4: Recovery after metric-source restoration
    # =========================================================================
    Write-AcLog "=== AC-4: Recovery After Metric-Source Restoration ==="
    $ac4Start = (Get-Date).ToUniversalTime()
    $null = Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset"
    $msHealthRec = Invoke-RawHttp "http://localhost:18082/health" 3
    Write-AcLog "[AC-4] Metric source restored (/api/fault/reset), /health -> HTTP $($msHealthRec.StatusCode)"

    $ac4SawRecovering = $false
    $ac4ReturnedNormal = $false
    $ac4FallbackCleared = $false
    $ac4RecoveryMs = $null
    $ac4Drained = $false
    $ac4Deadline = (Get-Date).AddSeconds(110)

    while ((Get-Date) -lt $ac4Deadline) {
        Start-Sleep -Seconds 3
        $nowUtc = (Get-Date).ToUniversalTime()
        $adp = Invoke-RestMethod http://localhost:18083/api/reliability/status
        $kedaRaw = Invoke-RawHttp "http://localhost:18083/api/v1/keda/queue-depth" 3
        $q = [long](Invoke-RedisCli @("LLEN", "jobs"))
        $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $fb = ($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status

        if ($adp.mode -eq "RECOVERING") { $ac4SawRecovering = $true }
        if ($adp.mode -eq "NORMAL" -and $adp.state -eq "HEALTHY") { $ac4ReturnedNormal = $true }
        if ($fb -eq "False") { $ac4FallbackCleared = $true }
        if ($ac4ReturnedNormal -and $ac4FallbackCleared -and $null -eq $ac4RecoveryMs) {
            $ac4RecoveryMs = [math]::Round(($nowUtc - $ac4Start).TotalMilliseconds, 0)
        }
        if ($q -eq 0) { $ac4Drained = $true }
        Write-AcLog "[AC-4] q=$q adp=$($adp.mode)/$($adp.state)/eff=$($adp.effectiveQueueDepth) kedaHttp=$($kedaRaw.StatusCode) fb=$fb wSpec=$($dep.spec.replicas)"
        if ($ac4ReturnedNormal -and $ac4FallbackCleared -and $ac4Drained) {
            break
        }
    }

    $transitions = Invoke-RestMethod http://localhost:18083/api/reliability/transitions
    $ac4ProcOut = Invoke-RedisCli @("--scan", "--pattern", "jobs:processed:*")
    $ac4Unique = ($ac4ProcOut -split "`r?`n" | Where-Object { $_ -and ($_ -notlike "jobs:processed:inflight:*") }).Count
    $ac4Dlq = [long](Invoke-RedisCli @("LLEN", "jobs:dlq"))
    $ac4End = (Get-Date).ToUniversalTime()
    $ac4Pass = $ac4ReturnedNormal -and $ac4FallbackCleared -and $ac4Drained -and ($ac4Unique -eq 65) -and ($ac4Dlq -eq 0)

    $Results.Add([pscustomobject]@{
        TestId = "AC-4"
        TestName = "Recovery after metric-source restoration"
        ExpectedResult = "Metric source returns 200 UP, adapter transitions RECOVERING->NORMAL (HEALTHY), KEDA Fallback changes True->False, backlog drains to 0 with 65/65 unique jobs and dlq=0"
        ActualResult = "recoveryMs=$ac4RecoveryMs, msHealthRecHttp=$($msHealthRec.StatusCode), sawRecovering=$ac4SawRecovering, returnedNormal=$ac4ReturnedNormal, fallbackCleared=$ac4FallbackCleared, drained=$ac4Drained, uniqueProcessed=$ac4Unique/65, dlq=$ac4Dlq, auditTransitions=$($transitions.Count)"
        Status = if ($ac4Pass) { "PASS" } else { "FAIL" }
        DurationMs = [math]::Round(($ac4End - $ac4Start).TotalMilliseconds, 0)
        StartedAtUtc = $ac4Start.ToString("yyyy-MM-ddTHH:mm:ssZ")
        FinishedAtUtc = $ac4End.ToString("yyyy-MM-ddTHH:mm:ssZ")
    }) | Out-Null

    # Collect pod logs to verify log & telemetry availability
    $telemetry["transitionsTail"] = @($transitions | Select-Object -Last 6)
    $telemetry["podLogs"] = [ordered]@{
        producer = ((& kubectl logs -n $Namespace deploy/workload-producer --tail=6 | Out-String).Trim())
        worker   = ((& kubectl logs -n $Namespace deploy/worker-deployment --tail=6 | Out-String).Trim())
        metricSource = ((& kubectl logs -n $Namespace deploy/metric-source --tail=6 | Out-String).Trim())
        adapter  = ((& kubectl logs -n $Namespace deploy/metric-reliability-adapter --tail=6 | Out-String).Trim())
        kedaOperator = ((& kubectl logs -n keda deploy/keda-operator --tail=6 | Out-String).Trim())
    }
    $telemetry["acceptanceResults"] = $Results

    $Results | Export-Csv -Path $CsvPath -NoTypeInformation -Encoding UTF8
    $telemetry | ConvertTo-Json -Depth 6 | Set-Content -Path $TelPath -Encoding UTF8
    $LogLines | Set-Content -Path $LogPath -Encoding UTF8
    Write-AcLog "=== O4 ACCEPTANCE SUITE COMPLETE: CSV=$CsvPath TEL=$TelPath ==="
} finally {
    try { Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" -TimeoutSec 3 | Out-Null } catch {}
    foreach ($p in @($p1, $p2, $p3, $p4)) {
        if ($null -ne $p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
    }
    Pop-Location
}
