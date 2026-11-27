param(
    [ValidateSet("o2-baseline", "o3-final")]
    [string]$Phase = "o3-final",
    [string]$Namespace = "event-driven-workload",
    [int]$WarmupTrials = 5,
    [int]$MeasuredLatencyTrials = 30,
    [int]$StochasticTrials = 3,
    [int]$JobSleepMs = 2500,
    [int]$DeclaredBatchSize = 10,
    [switch]$Execute
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
Push-Location $RootDir

$PhaseDir = Join-Path $RootDir "reports\kpi\$Phase"
$LogDir = Join-Path $RootDir "reports\kpi\trial-logs"
New-Item -ItemType Directory -Path $PhaseDir -Force | Out-Null
New-Item -ItemType Directory -Path $LogDir -Force | Out-Null

$LiveTrialsPath = Join-Path $PhaseDir "live-trials.json"
$LiveLogPath = Join-Path $LogDir "$Phase-live-execution.log"

if (-not $Execute) {
    Write-Host "[DRY-RUN] KPI Measurement Campaign Runner ($Phase)" -ForegroundColor Cyan
    Write-Host "  Namespace            : $Namespace"
    Write-Host "  Warmup Trials        : $WarmupTrials (marked WARMUP_EXCLUDED)"
    Write-Host "  Measured HTTP Trials : $MeasuredLatencyTrials (KPI-5 & KPI-6)"
    Write-Host "  Stochastic Trials    : $StochasticTrials per condition (KPI-1, KPI-3, KPI-4)"
    Write-Host "  Shared Envelope      : workers 1..10, targetValue=10, sleepMs=$JobSleepMs, declaredBatch=$DeclaredBatchSize"
    Write-Host "  Output Path          : $LiveTrialsPath"
    Write-Host "  Pass -Execute ONLY after obtaining experiment approval." -ForegroundColor Yellow
    Pop-Location
    exit 0
}

$Logs = New-Object System.Collections.Generic.List[string]
function Write-CampaignLog([string]$Msg) {
    $ts = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
    $line = "$ts $Msg"
    $Logs.Add($line) | Out-Null
    Write-Host $line
}

function Invoke-RedisCli([string[]]$ArgsList) {
    $allArgs = @("exec", "-n", $Namespace, "deploy/redis", "--", "redis-cli") + $ArgsList
    $out = & kubectl @allArgs 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "redis-cli failed: $out"
    }
    return ($out | Out-String).Trim()
}

function Get-WorkerStats {
    $raw = & docker exec desktop-control-plane crictl stats 2>$null
    $cpu = 0.0
    $memMb = 0.0
    foreach ($line in $raw) {
        if ($line -match '^\S+\s+worker-service\s+([0-9.]+)\s+([0-9.]+)(kB|MB|GB|B)') {
            $cpu += [double]$Matches[1]
            $val = [double]$Matches[2]
            $memMb += switch ($Matches[3]) {
                "GB" { $val * 1024.0 }
                "MB" { $val }
                "kB" { $val / 1024.0 }
                default { $val / (1024.0 * 1024.0) }
            }
        }
    }
    return @{ CpuPct = [math]::Round($cpu, 2); MemMb = [math]::Round($memMb, 2) }
}

$TrialRecords = New-Object System.Collections.Generic.List[object]
$p1 = $null; $p2 = $null; $p3 = $null; $p4 = $null

try {
    kubectl config use-context docker-desktop | Out-Null
    $p1 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/workload-producer 18081:8080" -PassThru -WindowStyle Hidden
    $p2 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-source 18082:8080" -PassThru -WindowStyle Hidden
    $p3 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/metric-reliability-adapter 18083:8080" -PassThru -WindowStyle Hidden
    $p4 = Start-Process kubectl -ArgumentList "port-forward -n $Namespace svc/worker-service 18084:8080" -PassThru -WindowStyle Hidden
    Start-Sleep -Seconds 4

    Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null
    Invoke-RedisCli @("FLUSHDB") | Out-Null

    $totalHttpTrials = $WarmupTrials + $MeasuredLatencyTrials
    Write-CampaignLog "=== Starting $Phase HTTP latency & error trials (total=$totalHttpTrials, warmup=$WarmupTrials) ==="

    for ($i = 1; $i -le $totalHttpTrials; $i++) {
        $isWarmup = $i -le $WarmupTrials
        $statusLabel = if ($isWarmup) { "WARMUP_EXCLUDED" } else { "MEASURED" }
        $started = (Get-Date).ToUniversalTime()
        $failed = 0
        $latMs = $null
        $notes = "Declared load batch size=$DeclaredBatchSize"

        try {
            $body = @{
                count = $DeclaredBatchSize
                jobType = "kpi-$Phase-load"
                payload = @{ sleepMs = 200 }
            } | ConvertTo-Json -Depth 4

            $sw = [System.Diagnostics.Stopwatch]::StartNew()
            $null = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs/batch" -ContentType "application/json" -Body $body -TimeoutSec 15
            $sw.Stop()
            $latMs = [math]::Round($sw.Elapsed.TotalMilliseconds, 2)
        } catch {
            $failed = 1
            $statusLabel = if ($isWarmup) { "WARMUP_EXCLUDED" } else { "FAILED" }
            $notes = "HTTP request failed: $($_.Exception.Message)"
        }

        $finished = (Get-Date).ToUniversalTime()
        $wStats = Get-WorkerStats
        $depJson = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
        $depth = [long](Invoke-RedisCli @("LLEN", "jobs"))

        $TrialRecords.Add([pscustomobject]@{
            trialId = "$($Phase.ToUpper())-LOAD-$i"
            phase = if ($Phase -eq "o2-baseline") { "O2_BASELINE" } else { "O3_FINAL" }
            condition = "DECLARED_LOAD"
            trialIndex = $i
            status = $statusLabel
            startedAt = $started.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
            finishedAt = $finished.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
            requestLatencyMs = $latMs
            scalingResponsivenessMs = $null
            httpRequestsTotal = 1
            httpRequestsFailed = $failed
            recovered = $null
            safetyViolated = $null
            workerCpuPct = $wStats.CpuPct
            workerMemMb = $wStats.MemMb
            workerReplicasObserved = [int]$depJson.spec.replicas
            redisQueueDepthPeak = $depth
            unseenAccumulatedWork = $null
            evidenceSource = "scripts/run-kpi-trials.ps1"
            notes = $notes
            syntheticFixture = $false
        }) | Out-Null

        Write-CampaignLog "Trial $i/$totalHttpTrials status=$statusLabel latMs=$latMs failed=$failed depth=$depth"
        Start-Sleep -Milliseconds 300
    }

    Write-CampaignLog "=== Repeating $StochasticTrials metric-failure + recovery probes per condition (F1=503, F2=latency, F3=malformed, F4=stale, F5=false-zero) ==="
    $faultModes = @(
        @{ Cond = "F1_503"; InjectUri = "http://localhost:18082/api/fault/enable"; Body = $null },
        @{ Cond = "F2_TIMEOUT"; InjectUri = "http://localhost:18082/failure/latency"; Body = (@{ latencyMs = 3500 } | ConvertTo-Json) },
        @{ Cond = "F3_MALFORMED"; InjectUri = "http://localhost:18082/failure/malformed/enable"; Body = $null },
        @{ Cond = "F4_STALE"; InjectUri = "http://localhost:18082/failure/stale/enable"; Body = (@{ staleAgeSeconds = 60 } | ConvertTo-Json) },
        @{ Cond = "F5_FALSE_ZERO"; InjectUri = "http://localhost:18082/failure/false-zero/enable"; Body = $null }
    )

    foreach ($fm in $faultModes) {
        for ($r = 1; $r -le $StochasticTrials; $r++) {
            Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null
            Invoke-RedisCli @("FLUSHDB") | Out-Null
            Start-Sleep -Seconds 3

            $started = (Get-Date).ToUniversalTime()
            $loadBody = @{ count = 70; jobType = "kpi-$Phase-$($fm.Cond)-$r"; payload = @{ sleepMs = $JobSleepMs } } | ConvertTo-Json -Depth 4
            $null = Invoke-RestMethod -Method Post -Uri "http://localhost:18081/api/jobs/batch" -ContentType "application/json" -Body $loadBody
            Start-Sleep -Seconds 3

            if ($null -eq $fm.Body) {
                $null = Invoke-RestMethod -Method Post -Uri $fm.InjectUri
            } else {
                $null = Invoke-RestMethod -Method Post -Uri $fm.InjectUri -ContentType "application/json" -Body $fm.Body
            }

            Start-Sleep -Seconds 15
            $adapterDuring = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status"
            $depDuring = (& kubectl get deployment worker-deployment -n $Namespace -o json | Out-String) | ConvertFrom-Json
            $depthDuring = [long](Invoke-RedisCli @("LLEN", "jobs"))

            # Restore and observe recovery
            $restoreUtc = (Get-Date).ToUniversalTime()
            Invoke-RestMethod -Method Post -Uri "http://localhost:18082/api/fault/reset" | Out-Null

            $recovered = $false
            $recoveryDeadline = (Get-Date).AddSeconds(120)
            while ((Get-Date) -lt $recoveryDeadline) {
                Start-Sleep -Seconds 5
                $adp = Invoke-RestMethod -Method Get -Uri "http://localhost:18083/api/reliability/status"
                $rem = [long](Invoke-RedisCli @("LLEN", "jobs"))
                if ($adp.state -eq "NORMAL" -and $rem -eq 0) {
                    $recovered = $true
                    break
                }
            }
            $finished = (Get-Date).ToUniversalTime()
            $safetyViolation = ([int]$depDuring.spec.replicas -lt 1) -or ($depthDuring -gt 0 -and [int]$adapterDuring.effectiveQueueDepth -eq 0 -and $adapterDuring.mode -ne "UNKNOWN_SAFE_FLOOR")

            $TrialRecords.Add([pscustomobject]@{
                trialId = "$($Phase.ToUpper())-$($fm.Cond)-$r"
                phase = if ($Phase -eq "o2-baseline") { "O2_BASELINE" } else { "O3_FINAL" }
                condition = $fm.Cond
                trialIndex = $r
                status = if ($recovered) { "MEASURED" } else { "FAILED" }
                startedAt = $started.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
                finishedAt = $finished.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
                requestLatencyMs = $null
                scalingResponsivenessMs = [math]::Round(($finished - $restoreUtc).TotalMilliseconds, 2)
                httpRequestsTotal = $null
                httpRequestsFailed = $null
                recovered = $recovered
                safetyViolated = $safetyViolation
                workerCpuPct = $null
                workerMemMb = $null
                workerReplicasObserved = [int]$depDuring.spec.replicas
                redisQueueDepthPeak = $depthDuring
                unseenAccumulatedWork = $depthDuring
                evidenceSource = "scripts/run-kpi-trials.ps1"
                notes = "adapterStateDuring=$($adapterDuring.state), effective=$($adapterDuring.effectiveQueueDepth)"
                syntheticFixture = $false
            }) | Out-Null

            Write-CampaignLog "Fault=$($fm.Cond) run=$r/$StochasticTrials recovered=$recovered safetyViolated=$safetyViolation depthDuring=$depthDuring replicasDuring=$($depDuring.spec.replicas)"
        }
    }

    $TrialRecords | ConvertTo-Json -Depth 6 | Set-Content -Path $LiveTrialsPath -Encoding UTF8
    $Logs | Set-Content -Path $LiveLogPath -Encoding UTF8
    Write-CampaignLog "Saved $($TrialRecords.Count) trial records to $LiveTrialsPath"
} finally {
    foreach ($proc in @($p1, $p2, $p3, $p4)) {
        if ($null -ne $proc -and -not $proc.HasExited) {
            Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
        }
    }
    Pop-Location
}
