# KPI Phase Summary — `o2-baseline`

- **Dataset ID:** `o2-baseline-existing-evidence`
- **Executed:** `true`
- **Configuration Version:** `keda-2.21.0+k8s-authoritative-v1`
- **Trial Records:** `18`
- **Notes:** Assembled strictly from verified existing O2 report artifacts without fabricating missing metrics.

| KPI | Status | Primary Value | Measured Trials | Warm-Up Excluded | Failed | Limitations |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| `KPI-1` | `FAIL` | 90.0 % safe trials | 10 | 0 | 0 | 1 safety violation(s) observed. Minimum repeated trials per condition=1 (< required 3). |
| `KPI-2` | `INSUFFICIENT_EVIDENCE` | MISSING (null) | 10 | 0 | 0 | No two-rater assessment sheet recorded for o2-baseline |
| `KPI-3` | `INSUFFICIENT_EVIDENCE` | 74504.0 ms (p95) | 6 | 0 | 0 | Minimum scaling responsiveness samples per condition=1 (total=6, < required 30 trials per condition excluding warm-up). |
| `KPI-4` | `INSUFFICIENT_EVIDENCE` | 100.0 % recovered | 8 | 0 | 0 | Minimum repeated recovery trials per condition=1 (< required 3 repeated trials per condition). |
| `KPI-5` | `INSUFFICIENT_EVIDENCE` | MISSING (null) | 0 | 0 | 0 | Minimum declared-load HTTP trials per condition=0 (total=0, < required 30 trials per condition excluding warm-up). |
| `KPI-6` | `INSUFFICIENT_EVIDENCE` | MISSING (null) | 0 | 0 | 0 | Minimum request latency samples per condition=0 (total=0, < required 30 trials per condition excluding warm-up). |
