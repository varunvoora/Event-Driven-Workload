param(
    [ValidateSet("baseline-vs-candidate", "ablation", "sensitivity", "all")]
    [string]$Suite = "all",
    [string]$Namespace = "event-driven-workload",
    [int]$BacklogSize = 70,
    [int]$JobSleepMs = 2800,
    [int]$FaultWindowSeconds = 32,
    [int]$PollIntervalSeconds = 4,
    [int]$BaselineVsCandidateRepeats = 2,
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir

New-Item -ItemType Directory -Path (Join-Path $RootDir "reports") -Force | Out-Null
$LogPath = Join-Path $RootDir "reports\o3-evaluation-execution.log"
$BaselineCsv = Join-Path $RootDir "reports\baseline-vs-candidate.csv"
$AblationCsv = Join-Path $RootDir "reports\ablation-results.csv"
$SensitivityCsv = Join-Path $RootDir "reports\sensitivity-results.csv"

$LogLines = New-Object System.Collections.Generic.List[string]
if (Test-Path $LogPath) {
    foreach ($existingLine in Get-Content $LogPath) { $LogLines.Add($existingLine) | Out-Null }
}

function Write-EvalLog([string]$Msg) {
    $ts = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $line = "$ts $Msg"
    $LogLines.Add($line) | Out-Null
    Write-Host $line
}

function Save-LogSnapshot {
    $LogLines | Set-Content -Path $LogPath -Encoding UTF8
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
        return [pscustomobject]@{ StatusCode = [int]$resp.StatusCode; Body = ($resp.Content -replace '\r?\n', ' ').Trim(); TimedOut = $false }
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
            return [pscustomobject]@{ StatusCode = $code; Body = $body; TimedOut = $false }
        }
        $msg = $_.Exception.Message
        return [pscustomobject]@{ StatusCode = if ($msg -match "timed out|timeout|canceled") { 408 } else { 0 }; Body = $msg; TimedOut = ($msg -match "timed out|timeout|canceled") }
    }
}

function Get-WorkerContainerStats {
    $raw = & docker exec desktop-control-plane crictl stats 2>$null
    $cpu = 0.0
    $memMb = 0.0
    $count = 0
    foreach ($line in $raw) {
        if ($line -match '^\S+\s+worker-service\s+([0-9.]+)\s+([0-9.]+)(kB|MB|GB|B)') {
            $cpu += [double]$Matches[1]
            $v = [double]$Matches[2]
            $memMb += switch ($Matches[3]) {
                "GB" { $v * 1024.0 }
                "MB" { $v }
                "kB" { $v / 1024.0 }
                default { $v / (1024.0 * 1024.0) }
            }
            $count++
        }
    }
    return [pscustomobject]@{
        CpuPct = [math]::Round($cpu, 2)
        MemMb  = [math]::Round($memMb, 2)
        Pods   = $count
    }
}

function Apply-ScaledObjectConfig(
    [int]$MinReplicas,
    [int]$MaxReplicas,
    [bool]$UseAdapter,
    [bool]$EnableFallback,
    [int]$KedaFallbackThreshold,
    [int]$KedaFallbackReplicas
) {
    $triggerUrl = if ($UseAdapter) {
        "http://metric-reliability-adapter.event-driven-workload.svc.cluster.local:8080/api/v1/keda/queue-depth"
    } else {
        "http://metric-source.event-driven-workload.svc.cluster.local:8080/metrics/queue-depth"
    }
    $valLoc = if ($UseAdapter) { "effectiveQueueDepth" } else { "queueDepth" }

    $fallbackBlock = if ($EnableFallback) {
@"
  fallback:
    failureThreshold: $KedaFallbackThreshold
    replicas: $KedaFallbackReplicas
    behavior: currentReplicasIfHigher
"@
    } else { "" }

    $yaml = @"
apiVersion: keda.sh/v1alpha1
kind: ScaledObject
metadata:
  name: worker-scaledobject
  namespace: $Namespace
  labels:
    app: worker-service
    app.kubernetes.io/part-of: event-driven-workload
spec:
  scaleTargetRef:
    apiVersion: apps/v1
    kind: Deployment
    name: worker-deployment
  pollingInterval: 5
  cooldownPeriod: 30
  minReplicaCount: $MinReplicas
  maxReplicaCount: $MaxReplicas
$fallbackBlock
  advanced:
    restoreToOriginalReplicaCount: false
    horizontalPodAutoscalerConfig:
      behavior:
        scaleDown:
          stabilizationWindowSeconds: 15
          policies:
            - type: Pods
              value: 1
              periodSeconds: 10
  triggers:
    - type: metrics-api
      metadata:
        url: "$triggerUrl"
        format: "json"
        valueLocation: "$valLoc"
        targetValue: "10"
        activationTargetValue: "0"
        timeout: "2s"
"@
    $yaml | kubectl apply -f - | Out-Null
    Start-Sleep -Seconds 3
}

$script:pfProd = $null
$script:pfMs = $null
$script:pfAdp = $null

function Restart-PortForwards {
    foreach ($p in @($script:pfProd, $script:pfMs, $script:pfAdp)) {
        if ($null -ne $p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
    }
    Start-Sleep -Seconds 1
    $script:pfProd = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/workload-producer 18081:8080" -PassThru -WindowStyle Hidden
    $script:pfMs   = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-source 18082:8080" -PassThru -WindowStyle Hidden
    $script:pfAdp  = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-reliability-adapter 18083:8080" -PassThru -WindowStyle Hidden
    Start-Sleep -Seconds 4
}

function Set-AdapterFailureThreshold([int]$FailureThreshold) {
    Write-EvalLog "[CONFIG] Updating ConfigMap FAILURE_THRESHOLD=$FailureThreshold and restarting adapter..."
    $cmYaml = (Get-Content (Join-Path $RootDir "kubernetes\configmap.yaml") -Raw) -replace 'FAILURE_THRESHOLD:\s*"\d+"', "FAILURE_THRESHOLD: `"$FailureThreshold`""
    $cmYaml | kubectl apply -f - | Out-Null
    kubectl rollout restart -n $Namespace deployment/metric-reliability-adapter | Out-Null
    kubectl rollout status -n $Namespace deployment/metric-reliability-adapter --timeout=90s | Out-Null
    Restart-PortForwards
}

function Ensure-CleanSystem([int]$ExpectedMinReplicas) {
    try { Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null } catch {}
    Invoke-RedisCli @("FLUSHDB") | Out-Null

    $deadline = (Get-Date).AddSeconds(65)
    while ((Get-Date) -lt $deadline) {
        try {
            $adp = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status" -TimeoutSec 3
            $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $fb = ($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status
            $spec = [int]$dep.spec.replicas
            $ready = if ($dep.status.readyReplicas) { [int]$dep.status.readyReplicas } else { 0 }
            $targetBaselineReady = ($ExpectedMinReplicas -eq 0 -and ($spec -le 1)) -or ($ExpectedMinReplicas -ge 1 -and $spec -ge 1 -and $ready -ge 1 -and $spec -le 2)
            if ($adp.state -eq "HEALTHY" -and $fb -ne "True" -and $targetBaselineReady) {
                return
            }
        } catch {}
        Start-Sleep -Seconds 3
    }
}

function Invoke-FaultTrial(
    [string]$RunId,
    [string]$ExperimentType,
    [string]$ConfigName,
    [bool]$UseAdapter,
    [bool]$EnableFallback,
    [int]$MinReplicasConfig,
    [int]$AdapterFailureThreshold,
    [int]$KedaFallbackThreshold,
    [int]$TrialBacklog,
    [string]$ScenarioId,
    [string]$ScenarioLabel,
    [string]$InjectUri,
    [string]$InjectBody
) {
    Write-EvalLog "=== [$ExperimentType] $RunId config=$ConfigName scenario=$ScenarioId backlog=$TrialBacklog adapter=$UseAdapter fallback=$EnableFallback minRep=$MinReplicasConfig FT=$AdapterFailureThreshold/$KedaFallbackThreshold ==="
    Ensure-CleanSystem $MinReplicasConfig

    $submittedUtc = (Get-Date).ToUniversalTime()
    $batchReq = @{ count = $TrialBacklog; jobType = "o3eval-$RunId"; payload = @{ sleepMs = $JobSleepMs } } | ConvertTo-Json -Depth 4
    $null = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs/batch" -ContentType "application/json" -Body $batchReq -TimeoutSec 10

    # Wait briefly until >= 1 worker pod is Ready so pre-fault state is actively processing across both O2 and O3
    $preDeadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $preDeadline) {
        Start-Sleep -Seconds 3
        $depWait = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $readyWait = if ($depWait.status.readyReplicas) { [int]$depWait.status.readyReplicas } else { 0 }
        if ($readyWait -ge 1 -and ([math]::Round(((Get-Date).ToUniversalTime() - $submittedUtc).TotalSeconds, 1)) -ge 6) {
            break
        }
    }

    $preDepth = [long](Invoke-RedisCli @("LLEN", "jobs"))
    $depPre = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $preReplicas = [int]$depPre.spec.replicas

    $faultStartUtc = (Get-Date).ToUniversalTime()
    if ([string]::IsNullOrEmpty($InjectBody)) {
        $null = Invoke-RestMethod -Method Post -Uri $InjectUri -TimeoutSec 5
    } else {
        $null = Invoke-RestMethod -Method Post -Uri $InjectUri -ContentType "application/json" -Body $InjectBody -TimeoutSec 5
    }

    $detectionMs = $null
    $fallbackMs = $null
    $minWorker = $preReplicas
    $maxWorker = $preReplicas
    $minFaultDepth = $preDepth
    $maxFaultDepth = $preDepth
    $unsafeCount = 0
    $cpuSamples = New-Object System.Collections.Generic.List[double]
    $memSamples = New-Object System.Collections.Generic.List[double]
    $observedAdapterModes = New-Object System.Collections.Generic.List[string]

    $polls = [int][math]::Ceiling($FaultWindowSeconds / [double]$PollIntervalSeconds)
    for ($p = 1; $p -le $polls; $p++) {
        Start-Sleep -Seconds $PollIntervalSeconds
        $nowUtc = (Get-Date).ToUniversalTime()
        $elapsedMs = [math]::Round(($nowUtc - $faultStartUtc).TotalMilliseconds, 0)

        $qDepth = [long](Invoke-RedisCli @("LLEN", "jobs"))
        $msRaw = Invoke-RawHttp "http://localhost:18082/api/v1/stats" 3
        $adp = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status" -TimeoutSec 3
        $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $hpa = (& kubectl get hpa keda-hpa-worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $cStats = Get-WorkerContainerStats

        $wSpec = [int]$dep.spec.replicas
        $hpaDes = if ($hpa.status.desiredReplicas -ne $null) { [int]$hpa.status.desiredReplicas } else { $wSpec }
        $kedaFb = (($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status -eq "True")
        $kedaActive = (($so.status.conditions | Where-Object { $_.type -eq "Active" }).status -eq "True")
        $triggerFailCount = if ($so.status.health."s0-metric-api-effectiveQueueDepth".numberOfFailures -ne $null) {
            [int]$so.status.health."s0-metric-api-effectiveQueueDepth".numberOfFailures
        } elseif ($so.status.health."s0-metric-api-queueDepth".numberOfFailures -ne $null) {
            [int]$so.status.health."s0-metric-api-queueDepth".numberOfFailures
        } else { 0 }

        $minWorker = [math]::Min($minWorker, $wSpec)
        $maxWorker = [math]::Max($maxWorker, $wSpec)
        $minFaultDepth = [math]::Min($minFaultDepth, $qDepth)
        $maxFaultDepth = [math]::Max($maxFaultDepth, $qDepth)
        $cpuSamples.Add($cStats.CpuPct) | Out-Null
        $memSamples.Add($cStats.MemMb) | Out-Null
        $observedAdapterModes.Add("$($adp.mode)/$($adp.state)/$($adp.failureReason)") | Out-Null

        if ($UseAdapter) {
            if ($null -eq $detectionMs -and ($adp.state -ne "HEALTHY" -or $adp.mode -ne "NORMAL" -or $triggerFailCount -gt 0)) {
                $detectionMs = $elapsedMs
            }
        } else {
            # Without adapter, only direct HTTP/KEDA trigger failure detection counts (blind to stale/false-zero HTTP 200)
            if ($null -eq $detectionMs -and $triggerFailCount -gt 0) {
                $detectionMs = $elapsedMs
            }
        }

        if ($null -eq $fallbackMs -and $kedaFb) {
            $fallbackMs = $elapsedMs
        }

        # Unsafe scaling decisions:
        # 1) Active backlog > 0 while workerSpec == 0 or hpaDesired == 0
        # 2) Semantic blindness while queued > 10: KEDA receives 200 false-zero (Active=False) OR trusts stale/zero causing unsafe scale-down
        $unsafeThisPoll = $false
        if ($qDepth -gt 0 -and ($wSpec -eq 0 -or $hpaDes -eq 0)) {
            $unsafeThisPoll = $true
        } elseif (-not $UseAdapter -and $qDepth -gt 10 -and ($ScenarioId -eq "S5_FALSE_ZERO" -or $ScenarioId -eq "S4_STALE")) {
            $unsafeThisPoll = $true
        } elseif ($UseAdapter -and $qDepth -gt 0 -and $adp.state -eq "HEALTHY" -and [long]$adp.effectiveQueueDepth -eq 0 -and ($ScenarioId -eq "S5_FALSE_ZERO" -or $ScenarioId -eq "S4_STALE")) {
            $unsafeThisPoll = $true
        }
        if ($unsafeThisPoll) { $unsafeCount++ }

        Write-EvalLog ("  [$RunId poll=$p/$polls t=${elapsedMs}ms] q=$qDepth msHttp=$($msRaw.StatusCode) adp=$($adp.state)/$($adp.failureReason)/eff=$($adp.effectiveQueueDepth) kedaTrigFail=$triggerFailCount fb=$kedaFb active=$kedaActive wSpec=$wSpec hpaDes=$hpaDes unsafe=$unsafeThisPoll cpu=$($cStats.CpuPct)% mem=$($cStats.MemMb)MB")
    }

    # Restore metric source and observe recovery & full queue drain
    $restoreUtc = (Get-Date).ToUniversalTime()
    Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" -TimeoutSec 5 | Out-Null

    $recoveryMs = $null
    $completedUtc = $null
    $recDeadline = (Get-Date).AddSeconds(110)
    while ((Get-Date) -lt $recDeadline) {
        Start-Sleep -Seconds 3
        $nowUtc = (Get-Date).ToUniversalTime()
        $qDepth = [long](Invoke-RedisCli @("LLEN", "jobs"))
        $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $adp = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status" -TimeoutSec 3
        $kedaFb = (($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status -eq "True")
        $wSpec = [int]$dep.spec.replicas
        $maxWorker = [math]::Max($maxWorker, $wSpec)
        $cStats = Get-WorkerContainerStats
        $cpuSamples.Add($cStats.CpuPct) | Out-Null
        $memSamples.Add($cStats.MemMb) | Out-Null

        if ($null -eq $recoveryMs) {
            $healthyCheck = if ($UseAdapter) { ($adp.state -eq "HEALTHY" -and (-not $kedaFb)) } else { (-not $kedaFb) -and ($wSpec -ge 1 -or $qDepth -eq 0) }
            if ($healthyCheck) {
                $recoveryMs = [math]::Round(($nowUtc - $restoreUtc).TotalMilliseconds, 0)
            }
        }
        if ($null -eq $completedUtc -and $qDepth -eq 0) {
            $completedUtc = $nowUtc
        }
        if ($null -ne $recoveryMs -and $null -ne $completedUtc) {
            break
        }
    }

    $endUtc = if ($null -ne $completedUtc) { $completedUtc } else { (Get-Date).ToUniversalTime() }
    $completionMs = [math]::Round(($endUtc - $submittedUtc).TotalMilliseconds, 0)
    $processedOut = Invoke-RedisCli @("--scan", "--pattern", "jobs:processed:*")
    $uniqueProcessed = if ([string]::IsNullOrWhiteSpace($processedOut)) { 0 } else {
        ($processedOut -split "`r?`n" | Where-Object { $_ -and ($_ -notlike "jobs:processed:inflight:*") }).Count
    }
    $dlqCount = [long](Invoke-RedisCli @("LLEN", "jobs:dlq"))
    $failedOrLost = [math]::Max($dlqCount, [math]::Max(0, $TrialBacklog - $uniqueProcessed))
    $throughput = if ($completionMs -gt 0) { [math]::Round(($uniqueProcessed * 1000.0) / $completionMs, 3) } else { 0.0 }
    $queueAccumulation = [math]::Max(0, ($maxFaultDepth - $preDepth))
    $cpuStats = $cpuSamples | Measure-Object -Average -Maximum
    $memStats = $memSamples | Measure-Object -Average -Maximum

    $row = [pscustomobject]@{
        RunId                     = $RunId
        ExperimentType            = $ExperimentType
        Configuration             = $ConfigName
        UseAdapter                = $UseAdapter
        EnableKedaFallback        = $EnableFallback
        MinReplicasConfig         = $MinReplicasConfig
        AdapterFailureThreshold   = $AdapterFailureThreshold
        KedaFallbackThreshold     = $KedaFallbackThreshold
        BacklogSize               = $TrialBacklog
        ScenarioId                = $ScenarioId
        ScenarioLabel             = $ScenarioLabel
        PreFaultDepth             = $preDepth
        MinFaultDepth             = $minFaultDepth
        MaxFaultDepth             = $maxFaultDepth
        QueueAccumulation         = $queueAccumulation
        MetricFailureDetectionMs  = $detectionMs
        FallbackActivationMs      = $fallbackMs
        MinWorkerReplicas         = $minWorker
        MaxWorkerReplicas         = $maxWorker
        UniqueProcessedJobs       = $uniqueProcessed
        FailedOrLostJobs          = $failedOrLost
        ThroughputJobsPerSec      = $throughput
        JobCompletionTimeMs       = $completionMs
        RecoveryTimeMs            = $recoveryMs
        WorkerCpuMeanPct          = [math]::Round($cpuStats.Average, 2)
        WorkerCpuPeakPct          = [math]::Round($cpuStats.Maximum, 2)
        WorkerMemMeanMb           = [math]::Round($memStats.Average, 2)
        WorkerMemPeakMb           = [math]::Round($memStats.Maximum, 2)
        UnsafeScalingDecisions    = $unsafeCount
        AdapterObservedStates     = (($observedAdapterModes | Select-Object -Unique) -join "; ")
        TimestampUtc              = $submittedUtc.ToString("yyyy-MM-ddTHH:mm:ssZ")
    }
    Write-EvalLog ("  [RESULT $RunId] detectMs=$detectionMs fbMs=$fallbackMs minW=$minWorker maxW=$maxWorker maxQ=$maxFaultDepth throughput=$throughput compMs=$completionMs recMs=$recoveryMs lost=$failedOrLost unsafe=$unsafeCount cpuMean=$($row.WorkerCpuMeanPct)% memMean=$($row.WorkerMemMeanMb)MB")
    Save-LogSnapshot
    return $row
}

$Scenarios = @(
    @{ Id = "S1_503"; Label = "HTTP 503 Unavailable"; Uri = "http://localhost:18082/api/fault/enable"; Body = "" },
    @{ Id = "S2_TIMEOUT"; Label = "Timeout 3500ms"; Uri = "http://localhost:18082/failure/latency"; Body = '{"latencyMs":3500}' },
    @{ Id = "S3_MALFORMED"; Label = "Malformed JSON"; Uri = "http://localhost:18082/failure/malformed/enable"; Body = "" },
    @{ Id = "S4_STALE"; Label = "Stale Metric (60s)"; Uri = "http://localhost:18082/failure/stale/enable"; Body = '{"staleAgeSeconds":60}' },
    @{ Id = "S5_FALSE_ZERO"; Label = "False-Zero While Queued"; Uri = "http://localhost:18082/failure/false-zero/enable"; Body = "" }
)

if ($DryRun) {
    Write-Host "[DRY-RUN] O3 Evaluation Plan (Suite=$Suite, Backlog=$BacklogSize, SleepMs=$JobSleepMs, FaultWindow=${FaultWindowSeconds}s)" -ForegroundColor Cyan
    Write-Host "  Baseline vs Candidate : 2 configs (O2_BASELINE vs O3_CANDIDATE) x 5 scenarios x $BaselineVsCandidateRepeats repeats = $(2 * 5 * $BaselineVsCandidateRepeats) runs"
    Write-Host "  Ablation Study        : 4 configs (ABL-0..ABL-3) x 2 scenarios (S1_503, S5_FALSE_ZERO) = 8 runs"
    Write-Host "  Sensitivity Matrix    : QD=(20,60,100) + FT=(1,2,4) = 6 runs"
    Pop-Location
    exit 0
}

$BaselineRows = New-Object System.Collections.Generic.List[object]
$AblationRows = New-Object System.Collections.Generic.List[object]
$SensitivityRows = New-Object System.Collections.Generic.List[object]

try {
    kubectl config use-context docker-desktop | Out-Null
    Restart-PortForwards

    if ($Suite -eq "baseline-vs-candidate" -or $Suite -eq "all") {
        Write-EvalLog "====== SUITE 1: O2 BASELINE vs O3 CANDIDATE ======"
        # 1) O2_BASELINE: direct metric-source, min=0, no fallback
        Apply-ScaledObjectConfig -MinReplicas 0 -MaxReplicas 10 -UseAdapter $false -EnableFallback $false -KedaFallbackThreshold 3 -KedaFallbackReplicas 2
        foreach ($sc in $Scenarios) {
            for ($rep = 1; $rep -le $BaselineVsCandidateRepeats; $rep++) {
                $r = Invoke-FaultTrial -RunId "BVC-O2-$($sc.Id)-R$rep" -ExperimentType "BASELINE_VS_CANDIDATE" `
                    -ConfigName "O2_BASELINE" -UseAdapter $false -EnableFallback $false -MinReplicasConfig 0 `
                    -AdapterFailureThreshold 0 -KedaFallbackThreshold 0 -TrialBacklog $BacklogSize `
                    -ScenarioId $sc.Id -ScenarioLabel $sc.Label -InjectUri $sc.Uri -InjectBody $sc.Body
                $BaselineRows.Add($r) | Out-Null
                $BaselineRows | Export-Csv -Path $BaselineCsv -NoTypeInformation -Encoding UTF8
            }
        }

        # 2) O3_CANDIDATE: adapter + failure detection (FT=2) + KEDA fallback (3 -> 2 replicas, min=1)
        kubectl apply -f kubernetes/worker-scaledobject.yaml | Out-Null
        Set-AdapterFailureThreshold 2
        foreach ($sc in $Scenarios) {
            for ($rep = 1; $rep -le $BaselineVsCandidateRepeats; $rep++) {
                $r = Invoke-FaultTrial -RunId "BVC-O3-$($sc.Id)-R$rep" -ExperimentType "BASELINE_VS_CANDIDATE" `
                    -ConfigName "O3_CANDIDATE" -UseAdapter $true -EnableFallback $true -MinReplicasConfig 1 `
                    -AdapterFailureThreshold 2 -KedaFallbackThreshold 3 -TrialBacklog $BacklogSize `
                    -ScenarioId $sc.Id -ScenarioLabel $sc.Label -InjectUri $sc.Uri -InjectBody $sc.Body
                $BaselineRows.Add($r) | Out-Null
                $BaselineRows | Export-Csv -Path $BaselineCsv -NoTypeInformation -Encoding UTF8
            }
        }
    }

    if ($Suite -eq "ablation" -or $Suite -eq "all") {
        Write-EvalLog "====== SUITE 2: ABLATION STUDY (ABL-0..ABL-3) ======"
        $ablScenarios = $Scenarios | Where-Object { $_.Id -in @("S1_503", "S5_FALSE_ZERO") }
        $ablConfigs = @(
            @{ Name = "ABL-0_NO_ADAPTER_NO_FALLBACK"; Adapter = $false; Fallback = $false; MinRep = 0; FT = 0; KedaFT = 0 },
            @{ Name = "ABL-1_FALLBACK_ONLY_NO_ADAPTER"; Adapter = $false; Fallback = $true; MinRep = 1; FT = 0; KedaFT = 3 },
            @{ Name = "ABL-2_ADAPTER_ONLY_NO_FALLBACK"; Adapter = $true; Fallback = $false; MinRep = 0; FT = 2; KedaFT = 0 },
            @{ Name = "ABL-3_FULL_ADAPTER_PLUS_FALLBACK"; Adapter = $true; Fallback = $true; MinRep = 1; FT = 2; KedaFT = 3 }
        )
        Set-AdapterFailureThreshold 2
        foreach ($cfg in $ablConfigs) {
            Apply-ScaledObjectConfig -MinReplicas $cfg.MinRep -MaxReplicas 10 -UseAdapter $cfg.Adapter -EnableFallback $cfg.Fallback -KedaFallbackThreshold ([math]::Max(1, $cfg.KedaFT)) -KedaFallbackReplicas 2
            foreach ($sc in $ablScenarios) {
                $r = Invoke-FaultTrial -RunId "ABL-$($cfg.Name.Substring(0,5))-$($sc.Id)" -ExperimentType "ABLATION" `
                    -ConfigName $cfg.Name -UseAdapter $cfg.Adapter -EnableFallback $cfg.Fallback -MinReplicasConfig $cfg.MinRep `
                    -AdapterFailureThreshold $cfg.FT -KedaFallbackThreshold $cfg.KedaFT -TrialBacklog $BacklogSize `
                    -ScenarioId $sc.Id -ScenarioLabel $sc.Label -InjectUri $sc.Uri -InjectBody $sc.Body
                $AblationRows.Add($r) | Out-Null
                $AblationRows | Export-Csv -Path $AblationCsv -NoTypeInformation -Encoding UTF8
            }
        }
    }

    if ($Suite -eq "sensitivity" -or $Suite -eq "all") {
        Write-EvalLog "====== SUITE 3: SENSITIVITY TESTING (QUEUE DEPTH & FAILURE THRESHOLD) ======"
        $s1 = $Scenarios | Where-Object { $_.Id -eq "S1_503" }
        # Dimension A: Queue depth sweep (FT=2, KedaFT=3)
        kubectl apply -f kubernetes/worker-scaledobject.yaml | Out-Null
        Set-AdapterFailureThreshold 2
        foreach ($qd in @(20, 60, 100)) {
            $r = Invoke-FaultTrial -RunId "SENS-QD-$qd-$($s1.Id)" -ExperimentType "SENSITIVITY_QUEUE_DEPTH" `
                -ConfigName "O3_QD_$qd" -UseAdapter $true -EnableFallback $true -MinReplicasConfig 1 `
                -AdapterFailureThreshold 2 -KedaFallbackThreshold 3 -TrialBacklog $qd `
                -ScenarioId $s1.Id -ScenarioLabel $s1.Label -InjectUri $s1.Uri -InjectBody $s1.Body
            $SensitivityRows.Add($r) | Out-Null
            $SensitivityRows | Export-Csv -Path $SensitivityCsv -NoTypeInformation -Encoding UTF8
        }

        # Dimension B: Consecutive metric-failure threshold sweep (Backlog=60)
        $ftMatrix = @(
            @{ AdpFT = 1; KedaFT = 1 },
            @{ AdpFT = 2; KedaFT = 3 },
            @{ AdpFT = 4; KedaFT = 5 }
        )
        foreach ($ft in $ftMatrix) {
            Set-AdapterFailureThreshold $ft.AdpFT
            Apply-ScaledObjectConfig -MinReplicas 1 -MaxReplicas 10 -UseAdapter $true -EnableFallback $true -KedaFallbackThreshold $ft.KedaFT -KedaFallbackReplicas 2
            $r = Invoke-FaultTrial -RunId "SENS-FT-$($ft.AdpFT)-K$($ft.KedaFT)" -ExperimentType "SENSITIVITY_FAILURE_THRESHOLD" `
                -ConfigName "O3_FT_$($ft.AdpFT)_KEDA_$($ft.KedaFT)" -UseAdapter $true -EnableFallback $true -MinReplicasConfig 1 `
                -AdapterFailureThreshold $ft.AdpFT -KedaFallbackThreshold $ft.KedaFT -TrialBacklog 60 `
                -ScenarioId $s1.Id -ScenarioLabel $s1.Label -InjectUri $s1.Uri -InjectBody $s1.Body
            $SensitivityRows.Add($r) | Out-Null
            $SensitivityRows | Export-Csv -Path $SensitivityCsv -NoTypeInformation -Encoding UTF8
        }
    }
} finally {
    Write-EvalLog "[CLEANUP] Restoring authoritative Kubernetes manifests (kubernetes/configmap.yaml + worker-scaledobject.yaml)..."
    try { Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null } catch {}
    try { kubectl apply -f kubernetes/configmap.yaml | Out-Null } catch {}
    try { kubectl apply -f kubernetes/worker-scaledobject.yaml | Out-Null } catch {}
    try { kubectl replace -f kubernetes/metric-reliability-adapter-deployment.yaml | Out-Null } catch {}
    try { kubectl rollout status -n $Namespace deployment/metric-reliability-adapter --timeout=90s | Out-Null } catch {}
    foreach ($p in @($script:pfProd, $script:pfMs, $script:pfAdp)) {
        if ($null -ne $p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
    }
    Save-LogSnapshot
    Pop-Location
}
