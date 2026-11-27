param(
    [string]$Namespace = "event-driven-workload",
    [int]$JobSleepMs = 2500
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir

$LogPath = Join-Path $RootDir "reports\normal-scaling-execution.log"
$CsvPath = Join-Path $RootDir "reports\normal-scaling-results.csv"
$SummaryJsonPath = Join-Path $RootDir "reports\normal-scaling-summary.json"
New-Item -ItemType Directory -Path (Join-Path $RootDir "reports") -Force | Out-Null

$LogLines = New-Object System.Collections.Generic.List[string]
$CsvRows = New-Object System.Collections.Generic.List[object]
$ConditionSummaries = New-Object System.Collections.Generic.List[object]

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

function Get-NodeContainerStats {
    $raw = & docker exec desktop-control-plane crictl stats 2>$null
    $workerCpu = 0.0
    $workerMemMb = 0.0
    $workerCount = 0
    $summaryParts = New-Object System.Collections.Generic.List[string]

    foreach ($line in $raw) {
        if ($line -match '^\S+\s+(worker-service|workload-producer|metric-source|metric-reliability-adapter|redis)\s+([0-9.]+)\s+([0-9.]+)(kB|MB|GB|B)') {
            $cname = $Matches[1]
            $cpu = [double]$Matches[2]
            $memVal = [double]$Matches[3]
            $memUnit = $Matches[4]
            $memMb = switch ($memUnit) {
                "GB" { $memVal * 1024.0 }
                "MB" { $memVal }
                "kB" { $memVal / 1024.0 }
                default { $memVal / (1024.0 * 1024.0) }
            }
            $summaryParts.Add("${cname}:${cpu}%/$([math]::Round($memMb,1))MB") | Out-Null
            if ($cname -eq "worker-service") {
                $workerCpu += $cpu
                $workerMemMb += $memMb
                $workerCount++
            }
        }
    }
    return [pscustomobject]@{
        WorkerCpuTotal = [math]::Round($workerCpu, 2)
        WorkerMemMbTotal = [math]::Round($workerMemMb, 2)
        WorkerContainers = $workerCount
        Summary = ($summaryParts -join "; ")
    }
}

function Sample-SystemState(
    [string]$Condition,
    [int]$TargetDepth,
    [string]$Phase,
    [datetime]$StartUtc,
    [string]$SubmittedAt,
    [ref]$FirstScaleUpAt,
    [string]$CompletedAt
) {
    $nowUtc = (Get-Date).ToUniversalTime()
    $ts = $nowUtc.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $elapsed = [math]::Round(($nowUtc - $StartUtc).TotalSeconds, 2)

    $prodStats = Invoke-RestMethod -Method Get -Uri "http://localhost:18081/api/jobs/stats"
    $msStats = Invoke-RestMethod -Method Get -Uri "http://localhost:18082/api/v1/stats"
    $adapterStatus = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status"
    $redisDepth = [long](Invoke-RedisCli @("LLEN", "jobs"))

    $soJson = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $hpaJson = (& kubectl get hpa keda-hpa-worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $depJson = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json

    $condReady = (($soJson.status.conditions | Where-Object { $_.type -eq "Ready" }).status)
    $condActive = (($soJson.status.conditions | Where-Object { $_.type -eq "Active" }).status)
    $condFallback = (($soJson.status.conditions | Where-Object { $_.type -eq "Fallback" }).status)

    $hpaCurrent = [int]$hpaJson.status.currentReplicas
    $hpaDesired = [int]$hpaJson.status.desiredReplicas
    $specReplicas = [int]$depJson.spec.replicas
    $readyReplicas = if ($depJson.status.readyReplicas) { [int]$depJson.status.readyReplicas } else { 0 }

    if ($hpaDesired -gt 1 -and [string]::IsNullOrEmpty($FirstScaleUpAt.Value)) {
        $FirstScaleUpAt.Value = $ts
    }

    # Aggregate completedJobs across all currently running worker pods via kube service/pod stats:
    $workerCompleted = 0L
    try {
        $wStats = Invoke-RestMethod -Method Get -Uri "http://localhost:18084/api/worker/stats"
        $workerCompleted = [long]$wStats.completedJobs
    } catch {
        $workerCompleted = -1L
    }

    # Count unique processed keys in Redis for exact multi-pod job completion total
    $processedKeys = Invoke-RedisCli @("--scan", "--pattern", "jobs:processed:*")
    $processedCount = 0
    if (-not [string]::IsNullOrWhiteSpace($processedKeys)) {
        $lines = $processedKeys -split "`r?`n" | Where-Object { $_ -and ($_ -notlike "jobs:processed:inflight:*") }
        $processedCount = $lines.Count
    }

    $cStats = Get-NodeContainerStats
    $minFloorOk = ($specReplicas -ge 1) -and ($hpaDesired -ge 1)

    $row = [ordered]@{
        Condition = $Condition
        TargetDepth = $TargetDepth
        Phase = $Phase
        Timestamp = $ts
        ElapsedSeconds = $elapsed
        SubmittedAt = $SubmittedAt
        FirstScaleUpAt = $FirstScaleUpAt.Value
        CompletedAt = $CompletedAt
        ProducerQueueDepth = [long]$prodStats.currentQueueDepth
        RedisQueueDepth = $redisDepth
        MetricSourceQueueDepth = [long]$msStats.queueDepth
        MetricSourceSeq = [long]$msStats.sequenceNumber
        AdapterMode = $adapterStatus.mode
        AdapterState = $adapterStatus.state
        AdapterEffectiveDepth = [long]$adapterStatus.effectiveQueueDepth
        AdapterDesiredReplicas = [int]$adapterStatus.desiredReplicas
        KedaReady = $condReady
        KedaActive = $condActive
        KedaFallback = $condFallback
        HpaCurrentReplicas = $hpaCurrent
        HpaDesiredReplicas = $hpaDesired
        WorkerSpecReplicas = $specReplicas
        WorkerReadyReplicas = $readyReplicas
        RedisProcessedUniqueTotal = $processedCount
        MinFloorVerified = $minFloorOk
        WorkerCpuPctTotal = $cStats.WorkerCpuTotal
        WorkerMemMbTotal = $cStats.WorkerMemMbTotal
        ClusterContainersSummary = $cStats.Summary
    }
    $CsvRows.Add([pscustomobject]$row) | Out-Null

    Write-Log ("[$Condition/$Phase] t=${elapsed}s redisDepth=$redisDepth msDepth=$($msStats.queueDepth) adapterMode=$($adapterStatus.mode) effective=$($adapterStatus.effectiveQueueDepth) kedaActive=$condActive fallback=$condFallback hpaDesired=$hpaDesired hpaCurrent=$hpaCurrent workerSpec=$specReplicas workerReady=$readyReplicas processedUnique=$processedCount workerCpu=$($cStats.WorkerCpuTotal)% workerMem=$($cStats.WorkerMemMbTotal)MB")
    return [pscustomobject]$row
}

$p1 = $null; $p2 = $null; $p3 = $null; $p4 = $null
try {
    Write-Log "=== Starting Normal Workload Experiment (D1=0, D2=10, D3=30, D4=70, D5=100, jobSleepMs=$JobSleepMs) ==="
    kubectl config use-context docker-desktop | Out-Null

    $p1 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/workload-producer 18081:8080" -PassThru -WindowStyle Hidden
    $p2 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-source 18082:8080" -PassThru -WindowStyle Hidden
    $p3 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-reliability-adapter 18083:8080" -PassThru -WindowStyle Hidden
    $p4 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/worker-service 18084:8080" -PassThru -WindowStyle Hidden

    Start-Sleep -Seconds 4
    $hProd = Invoke-RestMethod http://localhost:18081/health
    $hMs = Invoke-RestMethod http://localhost:18082/health
    $hAdp = Invoke-RestMethod http://localhost:18083/health
    $hWrk = Invoke-RestMethod http://localhost:18084/health
    Write-Log "Port-forwards healthy: producer=$($hProd.status) metricSource=$($hMs.status) adapter=$($hAdp.status) worker=$($hWrk.status)"

    # Ensure clean baseline: reset any faults and flush stale experiment keys
    Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null
    Invoke-RedisCli @("FLUSHDB") | Out-Null
    Start-Sleep -Seconds 6

    $conditions = @(
        @{ Name = "D1"; Count = 0 },
        @{ Name = "D2"; Count = 10 },
        @{ Name = "D3"; Count = 30 },
        @{ Name = "D4"; Count = 70 },
        @{ Name = "D5"; Count = 100 }
    )

    foreach ($cond in $conditions) {
        $cname = $cond.Name
        $count = [int]$cond.Count
        Write-Log "------------------------------------------------------------"
        Write-Log "Condition ${cname}: Target initial queue depth = $count"

        # Reset queue/processed keys between conditions so per-condition uniqueness is exact
        Invoke-RedisCli @("FLUSHDB") | Out-Null
        Start-Sleep -Seconds 2

        # Ensure workers are back to min=1 before starting next burst
        $waitBaselineDeadline = (Get-Date).AddSeconds(90)
        while ((Get-Date) -lt $waitBaselineDeadline) {
            $depCheck = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
            if ([int]$depCheck.spec.replicas -eq 1 -and [int]$depCheck.status.readyReplicas -eq 1) {
                break
            }
            Write-Log "Waiting for worker-deployment to return to 1 ready replica before $cname (current spec=$($depCheck.spec.replicas), ready=$($depCheck.status.readyReplicas))..."
            Start-Sleep -Seconds 5
        }

        $startUtc = (Get-Date).ToUniversalTime()
        $submittedAt = ""
        $firstScaleUpAt = ""
        $completedAt = ""

        # Precondition sample
        $null = Sample-SystemState $cname $count "precondition" $startUtc $submittedAt ([ref]$firstScaleUpAt) $completedAt

        if ($count -eq 0) {
            # D1: Observe steady-state queue depth 0 for 18 seconds (3+ KEDA polling cycles)
            for ($k = 1; $k -le 4; $k++) {
                Start-Sleep -Seconds 5
                $null = Sample-SystemState $cname $count "observe" $startUtc $submittedAt ([ref]$firstScaleUpAt) $completedAt
            }
            $completedAt = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
        } else {
            $submittedAt = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
            $loadOut = & "$PSScriptRoot\run-load.ps1" -Count $count -ProducerUrl "http://localhost:18081" -JobType "normal-$cname" -SleepMs $JobSleepMs
            Write-Log "Submitted ${count} jobs via scripts/run-load.ps1 at ${submittedAt}: $($loadOut -join ' ')"

            # Immediately sample initial peak queue depth
            $null = Sample-SystemState $cname $count "submitted" $startUtc $submittedAt ([ref]$firstScaleUpAt) $completedAt

            # Monitor active processing & scaling until queue=0 and all count jobs processed
            $drainDeadline = (Get-Date).AddSeconds(180)
            $drained = $false
            while ((Get-Date) -lt $drainDeadline) {
                Start-Sleep -Seconds 4
                $sample = Sample-SystemState $cname $count "active" $startUtc $submittedAt ([ref]$firstScaleUpAt) $completedAt
                if ($sample.RedisQueueDepth -eq 0 -and $sample.RedisProcessedUniqueTotal -ge $count) {
                    $completedAt = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
                    $drained = $true
                    Write-Log "Condition $cname drained 0 remaining queueDepth, uniqueProcessed=$($sample.RedisProcessedUniqueTotal)/$count at $completedAt"
                    break
                }
            }
            if (-not $drained) {
                throw "Timeout waiting for condition $cname queue to drain!"
            }

            # Observe scale-down back toward minReplicaCount=1 (up to 75s)
            $scaleDownDeadline = (Get-Date).AddSeconds(75)
            while ((Get-Date) -lt $scaleDownDeadline) {
                $sdSample = Sample-SystemState $cname $count "cooldown" $startUtc $submittedAt ([ref]$firstScaleUpAt) $completedAt
                if ($sdSample.WorkerSpecReplicas -eq 1 -and $sdSample.WorkerReadyReplicas -eq 1 -and $sdSample.HpaDesiredReplicas -eq 1) {
                    break
                }
                Start-Sleep -Seconds 6
            }
        }

        $condRows = $CsvRows | Where-Object { $_.Condition -eq $cname }
        $minSpec = ($condRows | Measure-Object -Property WorkerSpecReplicas -Minimum).Minimum
        $maxSpec = ($condRows | Measure-Object -Property WorkerSpecReplicas -Maximum).Maximum
        $maxReady = ($condRows | Measure-Object -Property WorkerReadyReplicas -Maximum).Maximum
        $maxHpaDesired = ($condRows | Measure-Object -Property HpaDesiredReplicas -Maximum).Maximum
        $maxObservedQueue = ($condRows | Measure-Object -Property RedisQueueDepth -Maximum).Maximum
        $finalRow = $condRows[-1]
        $peakCpu = ($condRows | Measure-Object -Property WorkerCpuPctTotal -Maximum).Maximum
        $peakMem = ($condRows | Measure-Object -Property WorkerMemMbTotal -Maximum).Maximum

        $summary = [ordered]@{
            Condition = $cname
            TargetDepth = $count
            MaxObservedRedisDepth = $maxObservedQueue
            SubmittedAt = $submittedAt
            FirstScaleUpAt = if ($firstScaleUpAt) { $firstScaleUpAt } else { "N/A (remained at 1)" }
            CompletedAt = $completedAt
            MinWorkerSpecReplicas = $minSpec
            MaxWorkerSpecReplicas = $maxSpec
            MaxWorkerReadyReplicas = $maxReady
            MaxHpaDesiredReplicas = $maxHpaDesired
            FinalWorkerReplicas = $finalRow.WorkerSpecReplicas
            FinalProcessedUnique = $finalRow.RedisProcessedUniqueTotal
            PeakWorkerCpuPct = $peakCpu
            PeakWorkerMemMb = $peakMem
            MinFloorPreserved = ($minSpec -ge 1)
        }
        $ConditionSummaries.Add([pscustomobject]$summary) | Out-Null
        Write-Log "Condition $cname SUMMARY: maxQueue=$maxObservedQueue maxHpaDesired=$maxHpaDesired maxReady=$maxReady finalReplicas=$($finalRow.WorkerSpecReplicas) processed=$($finalRow.RedisProcessedUniqueTotal)/$count peakCpu=${peakCpu}% peakMem=${peakMem}MB minFloorOk=$($minSpec -ge 1)"
    }

    $CsvRows | Export-Csv -Path $CsvPath -NoTypeInformation -Encoding UTF8
    $ConditionSummaries | ConvertTo-Json -Depth 4 | Set-Content -Path $SummaryJsonPath -Encoding UTF8
    $LogLines | Set-Content -Path $LogPath -Encoding UTF8
    Write-Host "[EXPERIMENT COMPLETE] CSV=$CsvPath LOG=$LogPath" -ForegroundColor Green
} finally {
    $p1, $p2, $p3, $p4 | Where-Object { $_ -ne $null } | Stop-Process -Force -ErrorAction SilentlyContinue
    Pop-Location
}
