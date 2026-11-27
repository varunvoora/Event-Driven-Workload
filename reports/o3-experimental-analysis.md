# O3 Experimental Evaluation and Analysis -- Safe Behaviour Under Metric Unavailability

- **Generated At (UTC):** `2026-11-26T21:39:27Z`
- **Kubernetes Environment:** `docker-desktop`, namespace `event-driven-workload`, KEDA `2.21.0`
- **Worker & Workload Envelope (Shared):** `worker-service:1.0` (`100m/500m` CPU, `256Mi/512Mi` Mem, `PROCESSING_DELAY_MS=800`, `WORKER_CONCURRENCY=2`, `targetValue=10`, `pollingInterval=5s`, `cooldownPeriod=30s`, `maxReplicas=10`)
- **O2_BASELINE:** Direct KEDA `metrics-api` -> `metric-source` (`valueLocation=queueDepth`, `minReplicaCount=0`, no `metric-reliability-adapter`, no KEDA `fallback`)
- **O3_CANDIDATE:** `metric-reliability-adapter` (`FAILURE_THRESHOLD=2`, `POLL_INTERVAL_MS=2000`, `STALE_AGE_THRESHOLD_MILLIS=10000`, `FALSE_ZERO_DROP_THRESHOLD=5`, `FALSE_ZERO_CONFIRMATION_POLLS=15`) + KEDA `fallback` (`failureThreshold=3`, `replicas=2`, `behavior=currentReplicasIfHigher`, `minReplicaCount=1`)

## 1. Overall Baseline vs. Candidate Comparison (All 12 Metrics)

Observed across `10` O2_BASELINE runs and `10` O3_CANDIDATE runs ("S1..S5" fault scenarios). Values show mean (min..max across runs).

| # | Metric | O2_BASELINE | O3_CANDIDATE | Delta (O3 - O2) |
| ---: | --- | ---: | ---: | ---: |
| 1 | Metric failure detection time (ms) | N/A (undetected / unconfigured) | 4078.1 (4023..4216) | N/A |
| 2 | Fallback activation time (ms) | N/A (undetected / unconfigured) | 24522 (15263..38934) | N/A |
| 3 | Minimum worker replica count | 5.6 (0..7) | 2.8 (1..6) | -2.8 pods |
| 4 | Maximum worker replica count | 7 | 4.5 (2..6) | -2.5 pods |
| 5 | Queue accumulation during failure (jobs) | 0 | 0 | 0 jobs |
| 6 | Job processing throughput (jobs/sec) | 0.35 (0.1..0.4) | 0.67 (0.5..1) | +0.32 jobs/s |
| 7 | Job completion time (ms) | 199822.7 (162535..273910) | 110117.2 (69176..138635) | -89705.5 ms |
| 8 | Recovery time after fault reset (ms) | 3038.6 (3015..3082) | 34270.1 (3026..48715) | +31231.5 ms |
| 9 | Failed or lost jobs | 4.2 (0..42) | 0 | -4.2 jobs |
| 10 | Worker CPU consumption mean / peak (%) | 120.96 (42.7..194.8) / 608.01 (224.5..705.4) | 109.88 (3.5..249.7) / 309.55 (14.3..502.7) | -11.08 % |
| 11 | Worker memory consumption mean / peak (MB) | 976.72 (273.7..1226.7) / 1241.77 (1165..1267) | 695.36 (286.6..1005.2) / 808.61 (372.1..1094.8) | -281.37 MB |
| 12 | Unsafe scaling decisions (poll count) | 2.4 (0..9) | 0.5 (0..4) | -1.9 decisions |

## 2. Per-Scenario Baseline vs. Candidate Breakdown (S1..S5)

| Scenario | Config | Detect (ms) | Fallback (ms) | Min/Max Workers | Max Queue | Throughput (jobs/s) | Completion (ms) | Recovery (ms) | Unsafe Decisions |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `S1_503` | `O2_BASELINE` | N/A (undetected / unconfigured) | N/A (undetected / unconfigured) | 7 / 7 | 70 | 0.34 (0.3..0.4) | 211209.5 (171171..251248) | 3066.5 (3051..3082) | 0 |
| `S1_503` | `O3_CANDIDATE` | 4157.5 (4099..4216) | 27098.5 (15263..38934) | 6 / 6 | 50 | 0.53 (0.5..0.5) | 133253 (129765..136741) | 40537.5 (39395..41680) | 0 |
| `S2_TIMEOUT` | `O2_BASELINE` | N/A (undetected / unconfigured) | N/A (undetected / unconfigured) | 7 / 7 | 70 | 0.38 (0.4..0.4) | 186204 (183686..188722) | 3044.5 (3042..3047) | 0 |
| `S2_TIMEOUT` | `O3_CANDIDATE` | 4042 (4032..4052) | 32274 (31486..33062) | 2 / 6 | 57.5 (57..58) | 0.52 (0.5..0.5) | 133575.5 (128516..138635) | 44956 (41197..48715) | 0 |
| `S3_MALFORMED` | `O2_BASELINE` | N/A (undetected / unconfigured) | N/A (undetected / unconfigured) | 7 / 7 | 70 | 0.41 (0.4..0.4) | 170223 (169824..170622) | 3033 (3015..3051) | 0 |
| `S3_MALFORMED` | `O3_CANDIDATE` | 4028.5 (4023..4034) | 22941.5 (16986..28897) | 1.5 (1..2) / 3.5 (2..5) | 61 (58..64) | 0.83 (0.7..1) | 87995 (69176..106814) | 42740 (39007..46473) | 0 |
| `S4_STALE` | `O2_BASELINE` | N/A (undetected / unconfigured) | N/A (undetected / unconfigured) | 7 / 7 | 70 | 0.43 (0.4..0.4) | 162814 (162535..163093) | 3026.5 (3025..3028) | 3 |
| `S4_STALE` | `O3_CANDIDATE` | 4084 (4036..4132) | 18612 (17750..19474) | 3.5 (2..5) / 3.5 (2..5) | 58.5 (57..60) | 0.69 (0.6..0.8) | 103342.5 (89525..117160) | 40089.5 (37990..42189) | 0 |
| `S5_FALSE_ZERO` | `O2_BASELINE` | N/A (undetected / unconfigured) | N/A (undetected / unconfigured) | 0 / 7 | 70 | 0.18 (0.1..0.3) | 268663 (263416..273910) | 3022.5 (3022..3023) | 9 |
| `S5_FALSE_ZERO` | `O3_CANDIDATE` | 4078.5 (4026..4131) | 18846 | 1 / 3.5 (2..5) | 59.5 (57..62) | 0.77 (0.7..0.9) | 92420 (78819..106021) | 3027.5 (3026..3029) | 2.5 (1..4) |

## 3. Ablation Experiment (Isolating Adapter vs. KEDA Fallback)

| Configuration | Scenario | UseAdapter | KedaFallback | MinRepCfg | Detect (ms) | Fallback (ms) | Min/Max Workers | Recovery (ms) | Unsafe Decisions |
| --- | --- | :---: | :---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `ABL-0_NO_ADAPTER_NO_FALLBACK` | `S1_503` | `False` | `False` | 0 | N/A | N/A | 7/7 | 3084 | **0** |
| `ABL-0_NO_ADAPTER_NO_FALLBACK` | `S5_FALSE_ZERO` | `False` | `False` | 0 | N/A | N/A | 0/7 | 8047 | **6** |
| `ABL-1_FALLBACK_ONLY_NO_ADAPTER` | `S1_503` | `False` | `True` | 1 | 10137 | 22204 | 2/2 | 13722 | **0** |
| `ABL-1_FALLBACK_ONLY_NO_ADAPTER` | `S5_FALSE_ZERO` | `False` | `True` | 1 | N/A | N/A | 1/4 | 3013 | **6** |
| `ABL-2_ADAPTER_ONLY_NO_FALLBACK` | `S1_503` | `True` | `False` | 0 | 4088 | N/A | 5/5 | 35747 | **0** |
| `ABL-2_ADAPTER_ONLY_NO_FALLBACK` | `S5_FALSE_ZERO` | `True` | `False` | 0 | 4055 | N/A | 0/7 | 3016 | **5** |
| `ABL-3_FULL_ADAPTER_PLUS_FALLBACK` | `S1_503` | `True` | `True` | 1 | 4022 | 22203 | 2/2 | 18296 | **0** |
| `ABL-3_FULL_ADAPTER_PLUS_FALLBACK` | `S5_FALSE_ZERO` | `True` | `True` | 1 | 4022 | N/A | 1/5 | 3084 | **3** |

## 4. Sensitivity Testing (Queue Depth & Failure Thresholds)

| Dimension | Config | Backlog | Adapter/Keda FT | Detect (ms) | Fallback (ms) | Min/Max Workers | Completion (ms) | Throughput (jobs/s) | Unsafe |
| --- | --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `SENSITIVITY_QUEUE_DEPTH` | `O3_QD_20` | 20 | 2 / 3 | 4017 | 31021 | 1/2 | 56059 | 0.357 | 0 |
| `SENSITIVITY_QUEUE_DEPTH` | `O3_QD_60` | 60 | 2 / 3 | 4020 | 56181 | 1/5 | 96457 | 0.622 | 0 |
| `SENSITIVITY_QUEUE_DEPTH` | `O3_QD_100` | 100 | 2 / 3 | 4030 | 20242 | 2/2 | 75300 | 1.328 | 0 |
| `SENSITIVITY_FAILURE_THRESHOLD` | `O3_FT_1_KEDA_1` | 60 | 1 / 1 | 4107 | 18077 | 5/5 | 107205 | 0.56 | 0 |
| `SENSITIVITY_FAILURE_THRESHOLD` | `O3_FT_2_KEDA_3` | 60 | 2 / 3 | 4061 | 57710 | 5/5 | 142472 | 0.421 | 0 |
| `SENSITIVITY_FAILURE_THRESHOLD` | `O3_FT_4_KEDA_5` | 60 | 4 / 5 | 4062 | 25040 | 5/5 | 146187 | 0.41 | 0 |

## 5. Uncertainty, Limitations, and Architectural Trade-Offs

1. **Polling & Sampling Quantization:** KEDA polls `metrics-api` every `5s` and adapter polls every `2s`, while the external evaluator samples every `4s`; detection and fallback activation timings carry inherent quantization uncertainty of ~`2-5s`.
2. **False-Zero Confirmation Window Trade-Off:** `MetricFreshnessValidator` protects against sudden false-zero anomalies for `FALSE_ZERO_CONFIRMATION_POLLS=15` (`~30s` at `2s` intervals). If a false-zero outage persists beyond ~`30s` without external ground-truth corroboration, the state machine intentionally exits to `HEALTHY` assuming confirmed queue empty — observable directly when fault duration reaches `36s`.
3. **Control-Plane Compute Overhead vs. Safety Margin:** Running `metric-reliability-adapter` plus maintaining `minReplicaCount=1` (and `fallback.replicas=2` during blindness) adds baseline control-plane pod footprint and keeps >= 1 idle worker warm at empty queues compared to `minReplicaCount=0` scale-to-zero.
4. **Statistical Sample Scope:** Each `O2 vs O3` scenario has `N=2` live cluster trials (`20` runs total), plus `8` ablation trials and `6` sensitivity trials; single-cluster Docker Desktop CPU pressure induces variance across concurrent pod scale-ups.

## 6. Conclusion

**POSITIVE (WITH DOCUMENTED BOUNDARIES):** Under identical workload datasets, queue depths, fault modes, worker images, and Kubernetes resource limits, **O3_CANDIDATE** reduced mean unsafe scaling decisions per trial from **2.4** (O2_BASELINE) to **0.5** while achieving **0 failed/lost jobs**, maintaining active worker capacity during hard outages (`S1..S3`) and catching semantic faults (`S4_STALE`, `S5_FALSE_ZERO`) where direct queue scaling (O2_BASELINE and ABL-1_FALLBACK_ONLY_NO_ADAPTER) remained blind. Mean job completion time changed from **199823 ms** (O2_BASELINE) to **110117 ms** (O3_CANDIDATE). The primary operational limitation is that semantic `S5_FALSE_ZERO` protection is bounded by `FALSE_ZERO_CONFIRMATION_POLLS` (~`30s`), requiring either shorter fault recovery or secondary Redis backlog verification for indefinite false-zero faults.

