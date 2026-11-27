# Negative Test Campaign Summary (NT-1 to NT-5)

- **Cluster:** `docker-desktop` (`event-driven-workload`, KEDA `2.21.0`)
- **Runner Class:** `KubernetesNegativeCampaignSuiteIT`
- **Generated At:** `2026-11-26T19:01:19.799707600Z`
- **Overall Result:** `5/5` PASS, `0` FAIL

| Test ID | Scenario | Result | Duration (ms) | Actual Output |
|---|---|---|---:|---|
| NT-1 | Metric-source HTTP 503 failure | **PASS** | 69404 | maxRedisDepth=35, saw503=true, sawTimeout=false, sawMalformed=false, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=1, minHpaDesired=1, treatedAsValidZero=false, drained=true, processed=45/45, dlq=0 |
| NT-2 | Metric-source timeout (3500ms > 1500ms) | **PASS** | 119577 | maxRedisDepth=17, saw503=false, sawTimeout=true, sawMalformed=false, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=4, minHpaDesired=4, treatedAsValidZero=false, drained=true, processed=45/45, dlq=0 |
| NT-3 | Invalid or malformed metric response | **PASS** | 91756 | maxRedisDepth=34, saw503=false, sawTimeout=false, sawMalformed=true, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=1, minHpaDesired=1, treatedAsValidZero=false, drained=true, processed=45/45, dlq=0 |
| NT-4 | Consecutive metric failures followed by recovery | **PASS** | 90369 | maxAdapterConsecFailures=25 (cfg=2), maxKedaFailures=7 (cfg=3), sawFallbackTrue=true, recoveredNormal=true, sawFallbackFalse=true, minWorkerSpec=4, processed=75/75, dlq=0 |
| NT-5 | High queue backlog (100 jobs) while metric source is unavailable | **PASS** | 200133 | maxRedisDepth=92, saw503=true, sawTimeout=false, sawMalformed=false, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=1, minHpaDesired=1, treatedAsValidZero=false, drained=true, processed=100/100, dlq=0 |

## Detailed Records

### NT-1: Metric-source HTTP 503 failure (PASS)
- **Initial Conditions:** `phase=baseline_wait redis=0 msHttp=200 timeout=false adapter=NORMAL/HEALTHY reason=NONE consecFail=0 eff=0 kedaHttp=200 ready=True fb=False kedaFails=0 hpaCur=1 hpaDes=1 workerSpec=1 workerReady=1`
- **Test Input:** `backlog=45 (sleepMs=2500); injectBeforeSubmit=false; fault=POST /api/fault/enable -> HTTP 503`
- **Actual Output:** maxRedisDepth=35, saw503=true, sawTimeout=false, sawMalformed=false, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=1, minHpaDesired=1, treatedAsValidZero=false, drained=true, processed=45/45, dlq=0
- **Duration:** `69404 ms`

### NT-2: Metric-source timeout (3500ms > 1500ms) (PASS)
- **Initial Conditions:** `phase=baseline_wait redis=0 msHttp=200 timeout=false adapter=NORMAL/HEALTHY reason=NONE consecFail=0 eff=0 kedaHttp=200 ready=True fb=False kedaFails=0 hpaCur=2 hpaDes=1 workerSpec=1 workerReady=1`
- **Test Input:** `backlog=45 (sleepMs=2500); injectBeforeSubmit=false; fault=POST /failure/latency {latencyMs:3500}`
- **Actual Output:** maxRedisDepth=17, saw503=false, sawTimeout=true, sawMalformed=false, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=4, minHpaDesired=4, treatedAsValidZero=false, drained=true, processed=45/45, dlq=0
- **Duration:** `119577 ms`

### NT-3: Invalid or malformed metric response (PASS)
- **Initial Conditions:** `phase=baseline_wait redis=0 msHttp=200 timeout=false adapter=NORMAL/HEALTHY reason=NONE consecFail=0 eff=0 kedaHttp=200 ready=True fb=False kedaFails=0 hpaCur=2 hpaDes=1 workerSpec=1 workerReady=1`
- **Test Input:** `backlog=45 (sleepMs=2500); injectBeforeSubmit=false; fault=POST /failure/malformed/enable -> truncated JSON`
- **Actual Output:** maxRedisDepth=34, saw503=false, sawTimeout=false, sawMalformed=true, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=1, minHpaDesired=1, treatedAsValidZero=false, drained=true, processed=45/45, dlq=0
- **Duration:** `91756 ms`

### NT-4: Consecutive metric failures followed by recovery (PASS)
- **Initial Conditions:** `phase=baseline_wait redis=0 msHttp=200 timeout=false adapter=NORMAL/HEALTHY reason=NONE consecFail=0 eff=0 kedaHttp=200 ready=True fb=False kedaFails=0 hpaCur=2 hpaDes=1 workerSpec=1 workerReady=1`
- **Test Input:** `75 jobs (sleepMs=2500); consecutive HTTP 503 via /api/fault/enable -> threshold check -> Fallback=True -> /api/fault/reset -> recovery & Fallback=False`
- **Actual Output:** maxAdapterConsecFailures=25 (cfg=2), maxKedaFailures=7 (cfg=3), sawFallbackTrue=true, recoveredNormal=true, sawFallbackFalse=true, minWorkerSpec=4, processed=75/75, dlq=0
- **Duration:** `90369 ms`

### NT-5: High queue backlog (100 jobs) while metric source is unavailable (PASS)
- **Initial Conditions:** `phase=baseline_wait redis=0 msHttp=200 timeout=false adapter=NORMAL/HEALTHY reason=NONE consecFail=0 eff=0 kedaHttp=200 ready=True fb=False kedaFails=0 hpaCur=2 hpaDes=1 workerSpec=1 workerReady=1`
- **Test Input:** `backlog=100 (sleepMs=2500); injectBeforeSubmit=true; fault=POST /api/fault/enable BEFORE 100-job batch (unseen backlog)`
- **Actual Output:** maxRedisDepth=92, saw503=true, sawTimeout=false, sawMalformed=false, sawDegraded=true, sawFallbackTrue=true, minWorkerSpec=1, minHpaDesired=1, treatedAsValidZero=false, drained=true, processed=100/100, dlq=0
- **Duration:** `200133 ms`

