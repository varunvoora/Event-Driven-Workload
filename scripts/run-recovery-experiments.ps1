param(
    [string]$Namespace = "event-driven-workload",
    [int]$BacklogSize = 75,
    [int]$JobSleepMs = 2800
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir

$LogPath = Join-Path $RootDir "reports\recovery-execution.log"
$CsvPath = Join-Path $RootDir "reports\recovery-results.csv"
$SummaryPath = Join-Path $RootDir "reports\recovery-summary.json"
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

function Invoke-RawHttp([string]$Url, [int]$TimeoutSec = 3) {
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
        return [pscustomobject]@{
            StatusCode = if ($msg -match "timed out|timeout|canceled") { 408 } else { 0 }
            Body = $msg
            TimedOut = ($msg -match "timed out|timeout|canceled")
        }
    }
}

function Count-ProcessedForIds([string[]]$JobIds) {
    if (-not $JobIds -or $JobIds.Count -eq 0) { return 0 }
    $keys = $JobIds | ForEach-Object { "jobs:processed:$_" }
    return [int](Invoke-RedisCli (@("EXISTS") + $keys))
}

function Get-AllWorkerPodsSnapshot {
    $podsJson = (& kubectl get pods -n $Namespace -l app=worker-service -o json | Out-String) | ConvertFrom-Json
    $completedTotal = 0L
    $failedTotal = 0L
    $retriedTotal = 0L
    $dupSkippedTotal = 0L
    $readyCount = 0
    foreach ($p in $podsJson.items) {
        $isReady = ($p.status.containerStatuses | Where-Object { $_.ready -eq $true }).Count -gt 0
        if ($isReady -and ($null -eq $p.metadata.deletionTimestamp)) {
            $readyCount++
        }
    }
    try {
        $w = Invoke-RestMethod -Method Get -Uri "http://localhost:18084/api/worker/stats" -TimeoutSec 3
        $failedTotal = [long]$w.failedJobs
        $retriedTotal = [long]$w.retriedJobs
        $dupSkippedTotal = [long]$w.duplicatesSkipped
        $completedTotal = [long]$w.completedJobs
    } catch {}
    return [pscustomobject]@{
        ReadyPods = $readyCount
        SamplePodCompleted = $completedTotal
        SamplePodFailed = $failedTotal
        SamplePodRetried = $retriedTotal
        SamplePodDupSkipped = $dupSkippedTotal
    }
}

function Sample-RecoveryState([string]$TestId, [string]$FaultName, [string]$Phase, [datetime]$StartUtc, [string[]]$SubmittedIds) {
    $nowUtc = (Get-Date).ToUniversalTime()
    $ts = $nowUtc.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $elapsed = [math]::Round(($nowUtc - $StartUtc).TotalSeconds, 2)

    $redisDepth = [long](Invoke-RedisCli @("LLEN", "jobs"))
    $dlqDepth = [long](Invoke-RedisCli @("LLEN", "jobs:dlq"))
    $processedCount = Count-ProcessedForIds $SubmittedIds

    $msRaw = Invoke-RawHttp "http://localhost:18082/api/v1/stats" 3
    $adpStatus = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status"
    $adpKeda = Invoke-RawHttp "http://localhost:18083/api/v1/keda/queue-depth" 3

    $soJson = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $hpaJson = (& kubectl get hpa keda-hpa-worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
    $depJson = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json

    $kedaReady = (($soJson.status.conditions | Where-Object { $_.type -eq "Ready" }).status)
    $kedaActive = (($soJson.status.conditions | Where-Object { $_.type -eq "Active" }).status)
    $kedaFallback = (($soJson.status.conditions | Where-Object { $_.type -eq "Fallback" }).status)
    $kedaFailCount = [int]$soJson.status.health.'s0-metric-api-effectiveQueueDepth'.numberOfFailures

    $hpaScalingActive = (($hpaJson.status.conditions | Where-Object { $_.type -eq "ScalingActive" }).reason)
    $hpaCurrent = [int]$hpaJson.status.currentReplicas
    $hpaDesired = [int]$hpaJson.status.desiredReplicas
    $workerSpec = [int]$depJson.spec.replicas
    $workerReady = if ($depJson.status.readyReplicas) { [int]$depJson.status.readyReplicas } else { 0 }

    $row = [ordered]@{
        TestId = $TestId
        FaultCondition = $FaultName
        Phase = $Phase
        Timestamp = $ts
        ElapsedSeconds = $elapsed
        RedisQueueDepth = $redisDepth
        RedisProcessedUnique = $processedCount
        RedisDlqDepth = $dlqDepth
        MetricSourceHttp = $msRaw.StatusCode
        MetricSourceTimedOut = $msRaw.TimedOut
        AdapterMode = $adpStatus.mode
        AdapterState = $adpStatus.state
        AdapterFailureReason = $adpStatus.failureReason
        AdapterMetricHealthy = $adpStatus.metricSourceHealthy
        AdapterEffectiveDepth = [long]$adpStatus.effectiveQueueDepth
        AdapterDesiredReplicas = [int]$adpStatus.desiredReplicas
        AdapterKedaHttp = $adpKeda.StatusCode
        KedaReady = $kedaReady
        KedaActive = $kedaActive
        KedaFallback = $kedaFallback
        KedaMetricFailures = $kedaFailCount
        HpaScalingActiveReason = $hpaScalingActive
        HpaCurrentReplicas = $hpaCurrent
        HpaDesiredReplicas = $hpaDesired
        WorkerSpecReplicas = $workerSpec
        WorkerReadyReplicas = $workerReady
    }
    $CsvRows.Add([pscustomobject]$row) | Out-Null

    Write-Log ("[$TestId/$Phase] t=${elapsed}s redis=$redisDepth processed=$processedCount/$($SubmittedIds.Count) dlq=$dlqDepth msHttp=$($msRaw.StatusCode) adapter=$($adpStatus.mode)/$($adpStatus.state) eff=$($adpStatus.effectiveQueueDepth) kedaHttp=$($adpKeda.StatusCode) fb=$kedaFallback failCnt=$kedaFailCount hpaReason=$hpaScalingActive cur=$hpaCurrent des=$hpaDesired spec=$workerSpec ready=$workerReady")
    return [pscustomobject]$row
}

$p1 = $null; $p2 = $null; $p3 = $null; $p4 = $null
try {
    Write-Log "=== Starting Recovery Verification Campaign (R1=HTTP 503, R2=Timeout, R3=Malformed, backlog=$BacklogSize) ==="
    kubectl config use-context docker-desktop | Out-Null

    $p1 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/workload-producer 18081:8080" -PassThru -WindowStyle Hidden
    $p2 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-source 18082:8080" -PassThru -WindowStyle Hidden
    $p3 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-reliability-adapter 18083:8080" -PassThru -WindowStyle Hidden
    $p4 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/worker-service 18084:8080" -PassThru -WindowStyle Hidden
    Start-Sleep -Seconds 4

    $scenarios = @(
        @{ Id = "R1"; Name = "HTTP 503 Recovery"; Uri = "http://localhost:18082/api/fault/enable"; Body = "" },
        @{ Id = "R2"; Name = "Timeout Recovery (3500ms)"; Uri = "http://localhost:18082/failure/latency"; Body = '{"latencyMs":3500}' },
        @{ Id = "R3"; Name = "Malformed Payload Recovery"; Uri = "http://localhost:18082/failure/malformed/enable"; Body = "" }
    )

    foreach ($sc in $scenarios) {
        $sid = $sc.Id
        $sname = $sc.Name
        Write-Log "============================================================"
        Write-Log "[$sid] Step 1: Verifying clean healthy baseline..."

        Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null
        Invoke-RedisCli @("FLUSHDB") | Out-Null

        $healthyDeadline = (Get-Date).AddSeconds(90)
        $baselineVerified = $false
        while ((Get-Date) -lt $healthyDeadline) {
            $adp = Invoke-RestMethod http://localhost:18083/api/reliability/status
            $msHealth = Invoke-RawHttp "http://localhost:18082/health" 3
            $so = (& kubectl get scaledobject worker-scaledobject -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $dep = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $fb = (($so.status.conditions | Where-Object { $_.type -eq "Fallback" }).status)
            $rdy = (($so.status.conditions | Where-Object { $_.type -eq "Ready" }).status)
            if ($adp.mode -eq "NORMAL" -and $msHealth.StatusCode -eq 200 -and $rdy -eq "True" -and $fb -eq "False" -and [int]$dep.spec.replicas -eq 1 -and [int]$dep.status.readyReplicas -eq 1) {
                $baselineVerified = $true
                break
            }
            Start-Sleep -Seconds 4
        }
        if (-not $baselineVerified) { throw "[$sid] Clean healthy baseline failed" }

        $startUtc = (Get-Date).ToUniversalTime()
        $wBefore = Get-AllWorkerPodsSnapshot
        $beforeSample = Sample-RecoveryState $sid $sname "before_failure" $startUtc @()

        # Step 2: Create workload backlog
        $batchReq = @{ count = $BacklogSize; jobType = "recovery-$sid"; payload = @{ sleepMs = $JobSleepMs; experiment = $sid } } | ConvertTo-Json -Depth 4
        $batchResp = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs/batch" -ContentType "application/json" -Body $batchReq
        $submittedIds = @($batchResp.jobIds)
        Write-Log "[$sid] Enqueued $($submittedIds.Count) jobs (producer queueDepth=$($batchResp.queueDepth)); waiting 4s for healthy backlog detection..."
        Start-Sleep -Seconds 4
        $preFaultSample = Sample-RecoveryState $sid $sname "backlog_created" $startUtc $submittedIds

        # Step 3: Inject failure
        $faultInjectedAt = (Get-Date).ToUniversalTime()
        if ([string]::IsNullOrEmpty($sc.Body)) {
            $inj = Invoke-RestMethod -Method Post -Uri $sc.Uri
        } else {
            $inj = Invoke-RestMethod -Method Post -Uri $sc.Uri -ContentType "application/json" -Body $sc.Body
        }
        Write-Log "[$sid] Injected fault at $($faultInjectedAt.ToString('o')): $($inj | ConvertTo-Json -Compress)"

        # Step 4: Observe until KEDA FALLBACK=True activates (poll up to 40s)
        $fallbackActivatedAt = $null
        $sawAdapterDegraded = $false
        $fbDeadline = (Get-Date).AddSeconds(40)
        while ((Get-Date) -lt $fbDeadline) {
            Start-Sleep -Seconds 4
            $fSample = Sample-RecoveryState $sid $sname "degraded" $startUtc $submittedIds
            if ($fSample.AdapterMode -eq "DEGRADED") { $sawAdapterDegraded = $true }
            if ($fSample.KedaFallback -eq "True" -and $null -eq $fallbackActivatedAt) {
                $fallbackActivatedAt = (Get-Date).ToUniversalTime()
                Write-Log "[$sid] KEDA Fallback=True confirmed at $($fallbackActivatedAt.ToString('o'))"
                break
            }
        }
        # Capture one extra degraded tick while Fallback=True
        Start-Sleep -Seconds 4
        $degradedSample = Sample-RecoveryState $sid $sname "degraded_fallback_active" $startUtc $submittedIds

        # Step 5: Restore metric-source
        $restoredAt = (Get-Date).ToUniversalTime()
        $resetOut = Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset"
        Write-Log "[$sid] Restored metric-source at $($restoredAt.ToString('o')): $($resetOut | ConvertTo-Json -Compress)"

        # Steps 6-11: Observe recovery milestones + full queue drain
        $metricOkAt = $null
        $adapterHealthyAt = $null
        $kedaFallbackClearedAt = $null
        $hpaValidMetricAt = $null
        $queueDrainedAt = $null

        $recoveryDeadline = (Get-Date).AddSeconds(180)
        while ((Get-Date) -lt $recoveryDeadline) {
            Start-Sleep -Seconds 4
            $rSample = Sample-RecoveryState $sid $sname "recovering_and_draining" $startUtc $submittedIds
            $nowUtc = (Get-Date).ToUniversalTime()

            if ($null -eq $metricOkAt -and $rSample.MetricSourceHttp -eq 200) { $metricOkAt = $nowUtc }
            if ($null -eq $adapterHealthyAt -and $rSample.AdapterMode -eq "NORMAL" -and $rSample.AdapterState -eq "HEALTHY") { $adapterHealthyAt = $nowUtc }
            if ($null -eq $kedaFallbackClearedAt -and $rSample.KedaFallback -eq "False") { $kedaFallbackClearedAt = $nowUtc }
            if ($null -eq $hpaValidMetricAt -and $rSample.KedaFallback -eq "False" -and $rSample.HpaScalingActiveReason -eq "ValidMetricFound") { $hpaValidMetricAt = $nowUtc }
            if ($null -eq $queueDrainedAt -and $rSample.RedisQueueDepth -eq 0 -and $rSample.RedisProcessedUnique -eq $submittedIds.Count) {
                $queueDrainedAt = $nowUtc
                Write-Log "[$sid] Queue drained to 0 with $($rSample.RedisProcessedUnique)/$($submittedIds.Count) unique processed at $($queueDrainedAt.ToString('o'))"
            }

            if ($null -ne $metricOkAt -and $null -ne $adapterHealthyAt -and $null -ne $kedaFallbackClearedAt -and $null -ne $hpaValidMetricAt -and $null -ne $queueDrainedAt) {
                Write-Log "[$sid] All recovery milestones observed (metric OK, adapter NORMAL, KEDA Fallback=False, HPA active, queue=0)."
                break
            }
        }

        # Final verification checks + Step 12 duplicate verification + Step 13 failed/retried check
        $finalSample = Sample-RecoveryState $sid $sname "recovered" $startUtc $submittedIds
        $uniqueProcessedCount = Count-ProcessedForIds $submittedIds
        $dlqCount = [long](Invoke-RedisCli @("LLEN", "jobs:dlq"))

        # Check all worker logs across live worker pods for duplicate completion entries on submitted jobIds, timeouts, retries
        $workerLogText = (& kubectl logs -n $Namespace -l app=worker-service --tail=500 2>&1) | Out-String
        $completedIdsSeenInLogs = @{}
        $duplicateCompletionsInLogs = 0
        $retriesInLogs = 0
        $dlqEventsInLogs = 0
        foreach ($line in ($workerLogText -split "`r?`n")) {
            if ($line -match 'event=job_completed' -and $line -match 'jobId=([a-zA-Z0-9-]+)') {
                $jid = $Matches[1]
                if ($submittedIds -contains $jid) {
                    if ($completedIdsSeenInLogs.ContainsKey($jid)) {
                        $duplicateCompletionsInLogs++
                    } else {
                        $completedIdsSeenInLogs[$jid] = $true
                    }
                }
            }
            if ($line -match 'event=job_requeued_for_retry') { $retriesInLogs++ }
            if ($line -match 'event=job_moved_to_dlq') { $dlqEventsInLogs++ }
        }

        $wAfter = Get-AllWorkerPodsSnapshot
        $metricRecoveryMs = if ($metricOkAt) { [math]::Round(($metricOkAt - $restoredAt).TotalMilliseconds) } else { -1 }
        $adapterRecoveryMs = if ($adapterHealthyAt) { [math]::Round(($adapterHealthyAt - $restoredAt).TotalMilliseconds) } else { -1 }
        $kedaFallbackClearMs = if ($kedaFallbackClearedAt) { [math]::Round(($kedaFallbackClearedAt - $restoredAt).TotalMilliseconds) } else { -1 }
        $hpaResumedMs = if ($hpaValidMetricAt) { [math]::Round(($hpaValidMetricAt - $restoredAt).TotalMilliseconds) } else { -1 }
        $totalDrainAfterRestoreMs = if ($queueDrainedAt) { [math]::Round(($queueDrainedAt - $restoredAt).TotalMilliseconds) } else { -1 }

        $recoveredAll = (
            $baselineVerified -and
            $sawAdapterDegraded -and
            ($null -ne $fallbackActivatedAt) -and
            ($null -ne $metricOkAt) -and
            ($null -ne $adapterHealthyAt) -and
            ($null -ne $kedaFallbackClearedAt) -and
            ($null -ne $hpaValidMetricAt) -and
            ($null -ne $queueDrainedAt) -and
            ($uniqueProcessedCount -eq $submittedIds.Count) -and
            ($dlqCount -eq 0) -and
            ($duplicateCompletionsInLogs -eq 0)
        )

        $sum = [ordered]@{
            TestId = $sid
            FaultCondition = $sname
            BaselineHealthyVerified = $baselineVerified
            SubmittedJobs = $submittedIds.Count
            SawAdapterDegraded = $sawAdapterDegraded
            FallbackActivated = ($null -ne $fallbackActivatedAt)
            RestoredAt = $restoredAt.ToString("o")
            MetricRecoveryMs = $metricRecoveryMs
            AdapterHealthyMs = $adapterRecoveryMs
            KedaFallbackClearedMs = $kedaFallbackClearMs
            HpaNormalScalingResumedMs = $hpaResumedMs
            QueueDrainAfterRestoreMs = $totalDrainAfterRestoreMs
            FinalAdapterMode = $finalSample.AdapterMode
            FinalKedaFallback = $finalSample.KedaFallback
            FinalHpaReason = $finalSample.HpaScalingActiveReason
            UniqueProcessed = $uniqueProcessedCount
            DuplicateCompletionsObserved = $duplicateCompletionsInLogs
            DlqFailedJobs = $dlqCount
            LogRetriesObserved = $retriesInLogs
            AllRecoveryCriteriaPassed = $recoveredAll
        }
        $Summaries.Add([pscustomobject]$sum) | Out-Null
        Write-Log "[$sid SUMMARY] fbActivated=$($sum.FallbackActivated) metricRec=${metricRecoveryMs}ms adapterRec=${adapterRecoveryMs}ms kedaClear=${kedaFallbackClearMs}ms hpaResumed=${hpaResumedMs}ms drain=${totalDrainAfterRestoreMs}ms processed=$uniqueProcessedCount/$($submittedIds.Count) dupLogs=$duplicateCompletionsInLogs dlq=$dlqCount PASS=$recoveredAll"
    }

    $CsvRows | Export-Csv -Path $CsvPath -NoTypeInformation -Encoding UTF8
    $Summaries | ConvertTo-Json -Depth 4 | Set-Content -Path $SummaryPath -Encoding UTF8
    $LogLines | Set-Content -Path $LogPath -Encoding UTF8
    Write-Host "[RECOVERY VERIFICATION COMPLETE] CSV=$CsvPath LOG=$LogPath" -ForegroundColor Green
} finally {
    try { Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null } catch {}
    $p1, $p2, $p3, $p4 | Where-Object { $_ -ne $null } | Stop-Process -Force -ErrorAction SilentlyContinue
    Pop-Location
}
