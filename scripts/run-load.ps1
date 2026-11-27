param(
    [int]$Count = 40,
    [string]$ProducerUrl = "http://localhost:8081",
    [string]$JobType = "standard",
    [int]$SleepMs = 0
)

$ErrorActionPreference = "Stop"
Write-Host "[LOAD] Submitting $Count jobs to $ProducerUrl/api/jobs/batch..." -ForegroundColor Cyan
$payloadMap = @{}
if ($SleepMs -gt 0) {
    $payloadMap["sleepMs"] = $SleepMs
}
$req = @{
    count = $Count
    jobType = $JobType
    payload = $payloadMap
}
$body = $req | ConvertTo-Json -Depth 4
$resp = Invoke-RestMethod -Method Post -Uri "$ProducerUrl/api/jobs/batch" -ContentType "application/json" -Body $body
$resp | ConvertTo-Json -Depth 4
