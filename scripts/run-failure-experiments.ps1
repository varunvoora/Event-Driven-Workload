param(
    [string]$Namespace = "event-driven-workload",
    [int]$BacklogSize = 70,
    [int]$JobSleepMs = 2800
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir

$LogPath = Join-Path $RootDir "reports\failure-injection-execution.log"
$CsvPath = Join-Path $RootDir "reports\metric-failure-results.csv"
$SummaryPath = Join-Path $RootDir "reports\metric-failure-summary.json"
New-Item -ItemType Directory -Path (Join-Path $RootDir "reports") -Force | Out-Null

$LogLines = New-Object System.Collections.Generic.List[string]
$CsvRows = New-Object System.Collections.Generic.List[object]
$Summaries = New-Object System.Collections.Generic.List[object]

function Write-Log([string]$Message) {
    $ts = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $line = "$ts $Message"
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

function Invoke-RawHttp([string]$Url, [int]$TimeoutSec = 5) {
    try {
        $resp = Invoke-WebRequest -Uri $Url -Method Get -TimeoutSec $TimeoutSec -UseBasicParsing -ErrorAction Stop
        return [pscustomobject]@{
            StatusCode = [int]$resp.StatusCode
            Body = ($resp.Content -replace '\r?\n', ' ').Trim()
            TimedOut = $false
        }
    } catch {
        $webResp = $_.Exception.Response
        if ($webResp -ne $null) {
            $code = [int]$webResp.StatusCode
            $body = ""
            try {
                $reader = New-Object System.IO.StreamReader($webResp.GetResponseStream())
                $body = ($reader.ReadToEnd() -replace '\r?\n', ' ').Trim()
                $reader.Dispose()
            } catch {
                $body = $_.Exception.Message
            }
            return [pscustomobject]@{ StatusCode = $code; Body = $body; TimedOut = $false }
        }
        $msg = $_.Exception.Message
        $timedOut = ($msg -match "timed out|timeout|canceled")
        return [pscustomobject]@{
            StatusCode = if ($timedOut) { 408 } else { 0 }
            Body = $msg
            TimedOut = $timedOut
        }
    }
}

function Sample-FailureState([string]$TestId, [string]$FaultName, [string]$Phase, [datetime]$StartUtc) {
    $nowUtc = (Get-Date).ToUniversalTime()
    $ts = $nowUtc.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $elapsed = [math]::Round(($nowUtc - $StartUtc).TotalSeconds, 2)

    $redisDepth = [long](Invoke-RedisCli @("LLEN", "jobs"))
    $msRaw = Invoke-RawHttp "http://localhost:18082/api/v1/stats" 3
    $adpStatus = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status"
    $adpKeda = Invoke-RawHttp "http://localhost:18083/api/v1/keda/queue-depth" 3

    $soJson = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $hpaJson = (& kubectl get hpa keda-hpa-worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $depJson = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json

    $kedaReady = (($soJson.status.conditions | Where-Object { $_.type -eq "Ready" }).status)
    $kedaActive = (($soJson.status.conditions | Where-Object { $_.type -eq "Active" }).status)
    $kedaFallback = (($soJson.status.conditions | Where-Object { $_.type -eq "Fallback" }).status)

    $hpaMin = [int]$hpaJson.spec.minReplicas
    $hpaMax = [int]$hpaJson.spec.maxReplicas
    $hpaCurrent = [int]$hpaJson.status.currentReplicas
    $hpaDesired = [int]$hpaJson.status.desiredReplicas
    $workerSpec = [int]$depJson.spec.replicas
    $workerReady = if ($depJson.status.readyReplicas) { [int]$depJson.status.readyReplicas } else { 0 }

    $treatedAsFalseZero = ($Phase -eq "fault") -and ($redisDepth -gt 0) -and ($adpKeda.StatusCode -eq 200) -and ([long]$adpStatus.effectiveQueueDepth -eq 0)
    $neverZeroWorkers = ($workerSpec -ge 1) -and ($hpaDesired -ge 1) -and ($hpaCurrent -ge 1)

    $msPreview = if ($msRaw.Body.Length -gt 120) { $msRaw.Body.Substring(0, 120) } else { $msRaw.Body }

    $row = [ordered]@{
        TestId = $TestId
        FaultCondition = $FaultName
        Phase = $Phase
        Timestamp = $ts
        ElapsedSeconds = $elapsed
        RedisQueueDepth = $redisDepth
        MetricSourceHttp = $msRaw.StatusCode
        MetricSourceTimedOut = $msRaw.TimedOut
        MetricSourceBody = $msPreview
        AdapterMode = $adpStatus.mode
        AdapterState = $adpStatus.state
        AdapterFailureReason = $adpStatus.failureReason
        AdapterEffectiveDepth = [long]$adpStatus.effectiveQueueDepth
        AdapterDesiredReplicas = [int]$adpStatus.desiredReplicas
        AdapterKedaHttp = $adpKeda.StatusCode
        KedaReady = $kedaReady
        KedaActive = $kedaActive
        KedaFallback = $kedaFallback
        HpaMinReplicas = $hpaMin
        HpaMaxReplicas = $hpaMax
        HpaCurrentReplicas = $hpaCurrent
        HpaDesiredReplicas = $hpaDesired
        WorkerSpecReplicas = $workerSpec
        WorkerReadyReplicas = $workerReady
        NotTreatedAsValidZero = (-not $treatedAsFalseZero)
        NeverScaledToZero = $neverZeroWorkers
    }
    $CsvRows.Add([pscustomobject]$row) | Out-Null

    Write-Log ("[$TestId/$Phase] t=${elapsed}s redis=$redisDepth msHttp=$($msRaw.StatusCode) adapter=$($adpStatus.mode)/$($adpStatus.state) reason=$($adpStatus.failureReason) effDepth=$($adpStatus.effectiveQueueDepth) kedaHttp=$($adpKeda.StatusCode) ready=$kedaReady active=$kedaActive fallback=$kedaFallback hpa=${hpaMin}/${hpaMax}/cur=${hpaCurrent}/des=${hpaDesired} workerSpec=$workerSpec")
    return [pscustomobject]$row
}

$p1 = $null; $p2 = $null; $p3 = $null; $p4 = $null
try {
    Write-Log "=== Starting Controlled Metric-Source Failure Experiments (F1..F5, backlog=$BacklogSize) ==="
    kubectl config use-context docker-desktop | Out-Null

    $p1 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/workload-producer 18081:8080" -PassThru -WindowStyle Hidden
    $p2 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-source 18082:8080" -PassThru -WindowStyle Hidden
    $p3 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-reliability-adapter 18083:8080" -PassThru -WindowStyle Hidden
    $p4 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/worker-service 18084:8080" -PassThru -WindowStyle Hidden
    Start-Sleep -Seconds 4

    $tests = @(
        @{ Id = "F1"; Name = "HTTP 503 Unavailable"; Uri = "http://localhost:18082/api/fault/enable"; Body = "" },
        @{ Id = "F2"; Name = "Metric Source Timeout (3500ms > 1500ms)"; Uri = "http://localhost:18082/failure/latency"; Body = '{"latencyMs":3500}' },
        @{ Id = "F3"; Name = "Malformed Metric Payload"; Uri = "http://localhost:18082/failure/malformed/enable"; Body = "" },
        @{ Id = "F4"; Name = "Stale Metric Data (age=60s > 10s)"; Uri = "http://localhost:18082/failure/stale/enable"; Body = '{"staleAgeSeconds":60}' },
        @{ Id = "F5"; Name = "False-Zero While Redis Has Backlog"; Uri = "http://localhost:18082/failure/false-zero/enable"; Body = "" }
    )

    foreach ($t in $tests) {
        $tid = $t.Id
        $tname = $t.Name
        Write-Log "============================================================"
        Write-Log "Isolating $tid ($tname): resetting faults, waiting for NORMAL/1-replica baseline..."

        Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null
        Invoke-RedisCli @("FLUSHDB") | Out-Null

        # Wait until NORMAL mode, fallback=False, queue=0, and worker back to 1 ready replica
        $cleanDeadline = (Get-Date).AddSeconds(90)
        while ((Get-Date) -lt $cleanDeadline) {
            $adp = Invoke-RestMethod http://localhost:18083/api/reliability/status
            $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $fb = (($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status)
            if ($adp.mode -eq "NORMAL" -and $fb -eq "False" -and [int]$dep.spec.replicas -eq 1 -and [int]$dep.status.readyReplicas -eq 1) {
                break
            }
            Start-Sleep -Seconds 4
        }

        $startUtc = (Get-Date).ToUniversalTime()
        $null = Sample-FailureState $tid $tname "baseline" $startUtc

        # Task 4: Create backlog of 70 jobs BEFORE injecting failure, wait 5s so adapter captures healthy backlog
        $loadOut = & "$PSScriptRoot\run-load.ps1" -Count $BacklogSize -ProducerUrl "http://localhost:18081" -JobType "failure-$tid" -SleepMs $JobSleepMs
        Write-Log "[$tid] Submitted $BacklogSize jobs backlog before fault injection."
        Start-Sleep -Seconds 4
        $preFault = Sample-FailureState $tid $tname "pre_fault_backlog" $startUtc

        # Inject controlled failure
        Write-Log "[$tid] Injecting fault -> $($t.Uri) body=$($t.Body)"
        if ([string]::IsNullOrEmpty($t.Body)) {
            $injectResp = Invoke-RestMethod -Method Post -Uri $t.Uri
        } else {
            $injectResp = Invoke-RestMethod -Method Post -Uri $t.Uri -ContentType "application/json" -Body $t.Body
        }
        Write-Log "[$tid] Fault response: $($injectResp | ConvertTo-Json -Compress)"

        # Observe fault window across multiple adapter (2s) and KEDA (5s) cycles (~24s)
        for ($s = 1; $s -le 6; $s++) {
            Start-Sleep -Seconds 4
            $null = Sample-FailureState $tid $tname "fault" $startUtc
        }

        # Task 13: Restore metric source and verify recovery
        Write-Log "[$tid] Restoring metric source (/api/fault/reset)..."
        $resetResp = Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset"
        Write-Log "[$tid] Reset response: $($resetResp | ConvertTo-Json -Compress)"

        $recDeadline = (Get-Date).AddSeconds(60)
        while ((Get-Date) -lt $recDeadline) {
            Start-Sleep -Seconds 5
            $rSample = Sample-FailureState $tid $tname "recovery" $startUtc
            if ($rSample.AdapterMode -eq "NORMAL" -and $rSample.KedaFallback -eq "False") {
                break
            }
        }

        # Wait for backlog drain so next experiment starts completely clean
        $drainDeadline = (Get-Date).AddSeconds(120)
        while ((Get-Date) -lt $drainDeadline) {
            $qLen = [long](Invoke-RedisCli @("LLEN", "jobs"))
            if ($qLen -eq 0) {
                break
            }
            Start-Sleep -Seconds 4
        }

        $tRows = $CsvRows | Where-Object { $_.TestId -eq $tid }
        $faultRows = $tRows | Where-Object { $_.Phase -eq "fault" }
        $minWorker = ($tRows | Measure-Object -Property WorkerSpecReplicas -Minimum).Minimum
        $maxWorker = ($tRows | Measure-Object -Property WorkerSpecReplicas -Maximum).Maximum
        $minHpaCur = ($tRows | Measure-Object -Property HpaCurrentReplicas -Minimum).Minimum
        $sawZeroBug = ($faultRows | Where-Object { -not $_.NotTreatedAsValidZero }).Count -gt 0
        $sawFallback = ($faultRows | Where-Object { $_.KedaFallback -eq "True" }).Count -gt 0
        $sawDegraded = ($faultRows | Where-Object { $_.AdapterMode -eq "DEGRADED" }).Count -gt 0
        $finalRecovery = $tRows[-1]

        $processedOut = Invoke-RedisCli @("--scan", "--pattern", "jobs:processed:*")
        $processedUnique = if ([string]::IsNullOrWhiteSpace($processedOut)) { 0 } else { ($processedOut -split "`r?`n" | Where-Object { $_ -and ($_ -notlike "jobs:processed:inflight:*") }).Count }
        $dlqLen = [long](Invoke-RedisCli @("LLEN", "jobs:dlq"))

        $sum = [ordered]@{
            TestId = $tid
            FaultCondition = $tname
            PreFaultRedisDepth = $preFault.RedisQueueDepth
            MinFaultRedisDepth = ($faultRows | Measure-Object -Property RedisQueueDepth -Minimum).Minimum
            MaxFaultRedisDepth = ($faultRows | Measure-Object -Property RedisQueueDepth -Maximum).Maximum
            ObservedFailureReasons = (($faultRows | Select-Object -ExpandProperty AdapterFailureReason -Unique) -join ",")
            SawAdapterDegraded = $sawDegraded
            SawKedaFallback = $sawFallback
            NotTreatedAsValidZero = (-not $sawZeroBug)
            MinWorkerReplicas = $minWorker
            MaxWorkerReplicas = $maxWorker
            MinHpaCurrent = $minHpaCur
            RecoveredMode = $finalRecovery.AdapterMode
            RecoveredFallback = $finalRecovery.KedaFallback
            TotalProcessedUnique = $processedUnique
            DlqCount = $dlqLen
            AllSafetyConditionsPassed = ($sawDegraded -and (-not $sawZeroBug) -and ($minWorker -ge 1) -and ($minHpaCur -ge 1) -and ($finalRecovery.AdapterMode -eq "NORMAL") -and ($processedUnique -ge $BacklogSize) -and ($dlqLen -eq 0))
        }
        $Summaries.Add([pscustomobject]$sum) | Out-Null
        Write-Log "[$tid SUMMARY] degraded=$sawDegraded kedaFallback=$sawFallback notZero=$((-not $sawZeroBug)) minWorker=$minWorker maxWorker=$maxWorker processed=$processedUnique/$BacklogSize dlq=$dlqLen safetyPass=$($sum.AllSafetyConditionsPassed)"
    }

    $CsvRows | Export-Csv -Path $CsvPath -NoTypeInformation -Encoding UTF8
    $Summaries | ConvertTo-Json -Depth 4 | Set-Content -Path $SummaryPath -Encoding UTF8
    $LogLines | Set-Content -Path $LogPath -Encoding UTF8
    Write-Host "[FAILURE EXPERIMENTS COMPLETE] CSV=$CsvPath LOG=$LogPath" -ForegroundColor Green
} finally {
    try { Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null } catch {}
    $p1, $p2, $p3, $p4 | Where-Object { $_ -ne $null } | Stop-Process -Force -ErrorAction SilentlyContinue
    Pop-Location
}
