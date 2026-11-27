# Event-Driven Workload — Unit & Policy Negative Test Report (NT-1 to NT-5)

- **Generated At:** `2026-11-27T09:17:43.451143200Z`
- **Configuration Version:** `1.0.0-SNAPSHOT/policy-v1`
- **Result Summary:** `5/5` passed, `0` failed

## Summary Matrix

| Test ID | Scenario | Environment | Status | Queue Intact | Unique Jobs | Min/Max/Final Replicas | Recovery |
|---|---|---|---|---|---|---|---|
| NT-1 | Scaling to zero while jobs accumulate (false-zero protection) | unit-policy-harness | PASS | true | true (`0` dups) | `3/3/2` | true (`10000ms`) |
| NT-2 | Metric source becomes unavailable (HTTP 503 outage) | unit-policy-harness | PASS | true | true (`0` dups) | `1/3/1` | true (`4000ms`) |
| NT-3 | Unexpected incident during operation (stale frozen telemetry + latency timeout) | unit-policy-harness | PASS | true | true (`0` dups) | `2/2/1` | true (`4000ms`) |
| NT-4 | Retry, timeout and concurrency duplicate work prevention | unit-concurrency-harness | PASS | true | true (`0` dups) | `2/2/2` | true (`100ms`) |
| NT-5 | Control-plane / dependency outage prevents premature recovery and bounds recovery on restore | unit-policy-harness | PASS | true | true (`0` dups) | `1/1/1` | true (`2000ms`) |

## Detailed Evidence Per Test

### NT-1: Scaling to zero while jobs accumulate (false-zero protection) (PASS)

- **Configuration Version:** `1.0.0-SNAPSHOT/policy-v1`
- **Fixture ID / Seed:** `nt1-false-zero-fixture` / `seed-nt1-25jobs`
- **Preconditions:** `{   "initialQueueDepth" : 25,   "initialRecommendedReplicas" : 3,   "initialMode" : "NORMAL" }`
- **Fault Injected:** `FALSE_ZERO_TELEMETRY` on `metric-source/false-zero` at `2026-11-26T00:00:02Z`
- **Expected Behaviour:** Detect sudden 25->0 drop as FALSE_ZERO_ANOMALY, hold effectiveQueueDepth >= 10, keep recommendedReplicas >= 1, and recover cleanly to NORMAL when backlog drains.
- **Actual Behaviour:** Observed mode=DEGRADED, effectiveDepth=25, minReplicas=3, recoveredMode=NORMAL
- **Queue Integrity:** All 28 accumulated jobs preserved through fault and drained.
- **Completed Job Uniqueness:** 28 unique fixture jobs accounted with 0 duplicates.
- **Worker Replica Count:** Replicas never collapsed below 1 during false-zero outage (min=3, max=3).
- **Recovery Verification:** Recovered cleanly through RECOVERING -> NORMAL.
- **Artifacts:** `NT-1.log`, `NT-1-measurements.json`, `NT-1-record.json`

### NT-2: Metric source becomes unavailable (HTTP 503 outage) (PASS)

- **Configuration Version:** `1.0.0-SNAPSHOT/policy-v1`
- **Fixture ID / Seed:** `nt2-http503-fixture` / `seed-nt2-outage`
- **Preconditions:** `{   "initialQueueDepth" : 20,   "replicas" : 2,   "mode" : "NORMAL" }`
- **Fault Injected:** `HTTP_503_UNAVAILABLE` on `metric-source` at `2026-11-26T00:05:02Z`
- **Expected Behaviour:** Never substitute 0 for unavailable telemetry; transition DEGRADED_STALE -> SAFE_DEGRADED, expose 503 fallback signal holding >= 2 replicas, and recover via RECOVERING -> NORMAL.
- **Actual Behaviour:** Poll 1 held depth=20; Poll 2 entered SAFE_DEGRADED with safeExpose=false recommended=2; recovered to HEALTHY
- **Queue Integrity:** All 22 jobs preserved across outage and drained after recovery.
- **Completed Job Uniqueness:** 22 unique jobs completed once each.
- **Worker Replica Count:** Worker capacity held at 2 during 503 outage; scaled to 3 on recovery.
- **Recovery Verification:** Recovered from SAFE_DEGRADED -> RECOVERING -> NORMAL.
- **Artifacts:** `NT-2.log`, `NT-2-measurements.json`, `NT-2-record.json`

### NT-3: Unexpected incident during operation (stale frozen telemetry + latency timeout) (PASS)

- **Configuration Version:** `1.0.0-SNAPSHOT/policy-v1`
- **Fixture ID / Seed:** `nt3-stale-timeout-incident` / `seed-nt3-incident`
- **Preconditions:** `{   "initialQueueDepth" : 15,   "observedReplicas" : 2,   "mode" : "NORMAL" }`
- **Fault Injected:** `STALE_TIMESTAMP_AND_TIMEOUT` on `metric-source + worker` at `2026-11-26T00:10:03Z`
- **Expected Behaviour:** Reject stale timestamped 0 metric, escalate stale+timeout to SAFE_DEGRADED without scale-down, and recover once fresh telemetry resumes.
- **Actual Behaviour:** Stale sample held depth=15; timeout escalated to SAFE_DEGRADED holding 2 replicas; recovered to HEALTHY
- **Queue Integrity:** 15/15 jobs preserved through stale+timeout incident.
- **Completed Job Uniqueness:** No duplicate job completion during incident.
- **Worker Replica Count:** Replica count stayed >= 2 during incident.
- **Recovery Verification:** Recovered cleanly once monotonic fresh telemetry returned.
- **Artifacts:** `NT-3.log`, `NT-3-measurements.json`, `NT-3-record.json`

### NT-4: Retry, timeout and concurrency duplicate work prevention (PASS)

- **Configuration Version:** `1.0.0-SNAPSHOT/policy-v1`
- **Fixture ID / Seed:** `nt4-concurrency-retry` / `seed-nt4-dup-race`
- **Preconditions:** `{   "concurrentThreads" : 8,   "uniqueJobs" : 12,   "totalDeliveries" : 36 }`
- **Fault Injected:** `CONCURRENT_DUPLICATE_AND_TIMEOUT_RETRY` on `worker-execution-pipeline` at `2026-11-27T09:17:43.341571400Z`
- **Expected Behaviour:** Atomic in-flight claim + first-completion guard ensures exactly 1 successful completion per unique jobId (0 duplicate executions).
- **Actual Behaviour:** Processed 36 concurrent deliveries -> 12 unique completions, 24 duplicates blocked, 0 duplicate executions.
- **Queue Integrity:** All 12 unique jobs accounted for without corruption.
- **Completed Job Uniqueness:** maxExecutionsPerJob=1, duplicateExecutions=0
- **Worker Replica Count:** Concurrency harness kept active worker pool available.
- **Recovery Verification:** Zero corrupt state after concurrent retries.
- **Artifacts:** `NT-4.log`, `NT-4-measurements.json`, `NT-4-record.json`

### NT-5: Control-plane / dependency outage prevents premature recovery and bounds recovery on restore (PASS)

- **Configuration Version:** `1.0.0-SNAPSHOT/policy-v1`
- **Fixture ID / Seed:** `nt5-dependency-outage` / `seed-nt5-bounded-outage`
- **Preconditions:** `{   "initialQueueDepth" : 10,   "minReplicas" : 1,   "mode" : "NORMAL" }`
- **Fault Injected:** `EXTENDED_DEPENDENCY_OUTAGE` on `redis + scaling-control-plane` at `2026-11-26T00:20:02Z`
- **Expected Behaviour:** While dependency outage persists, stay SAFE_DEGRADED with replicas >= 1 (do not mark recovered early); once dependency restores, converge to NORMAL within bounded recovery threshold (2 polls).
- **Actual Behaviour:** Held SAFE_DEGRADED for 6 consecutive outage polls with replicas=1; recovered in 2 polls after restore (RECOVERING -> HEALTHY).
- **Queue Integrity:** 10/10 jobs preserved until recovery.
- **Completed Job Uniqueness:** All 10 jobs unique.
- **Worker Replica Count:** Minimum worker capacity (>= 1) maintained across all 6 outage polls.
- **Recovery Verification:** No premature recovery during outage; bounded 2-poll recovery after restoration.
- **Artifacts:** `NT-5.log`, `NT-5-measurements.json`, `NT-5-record.json`

