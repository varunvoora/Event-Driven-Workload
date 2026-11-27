# Results and Discussion — Event-Driven Workload

Every figure below is cited directly from verified experiment artifacts under [`reports/`](file:///A:/Event-Driven-Workload/reports/).

---

## 1. Normal Workload Scaling Results (`D1`–`D5`)

Source: [`reports/normal-scaling-summary.json`](file:///A:/Event-Driven-Workload/reports/normal-scaling-summary.json) (`210/210` jobs processed uniquely, `0` DLQ)

| Condition | Target Depth | Max Redis Depth | Min/Max/Final Replicas | Unique Completed | Peak Worker CPU (%) | Peak Worker Mem (MB) | Min Floor (`>= 1`) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | :---: |
| **D1** | `0` | `0` | `1 / 1 / 1` | `0 / 0` | `6.01%` | `183.7` | Preserved |
| **D2** | `10` | `8` | `1 / 1 / 1` | `10 / 10` | `7.96%` | `185.7` | Preserved |
| **D3** | `30` | `28` | `1 / 3 / 1` | `30 / 30` | `101.89%` | `321.1` | Preserved |
| **D4** | `70` | `68` | `1 / 6 / 1` | `70 / 70` | `482.73%` | `557.02` | Preserved |
| **D5** | `100` | `92` | `1 / 9 / 1` | `100 / 100` | `531.13%` | `852.87` | Preserved |

## 2. Fault Injection (`F1`–`F5`) & Recovery (`R1`–`R3`) Findings

- **Failure Injection ([`metric-failure-summary.json`](file:///A:/Event-Driven-Workload/reports/metric-failure-summary.json)):**
  - `F1` (HTTP 503), `F2` (Timeout `3500ms`), `F3` (Malformed JSON), and `F4` (Stale `60s`): all `4` passed with `NotTreatedAsValidZero=true`, `SawKedaFallback=true`, `70/70` unique jobs processed (`dlq=0`).
  - **`F5` (False-Zero With Backlog): FAILED.** After `~30s` (`FALSE_ZERO_CONFIRMATION_POLLS=15`), the adapter emitted `effectiveQueueDepth=0` (`NORMAL/HEALTHY`, HTTP `200`, `KedaFallback=false`) while `40 -> 28` jobs remained in Redis (`workerSpec` dropped `5 -> 4`).
- **Recovery Verification ([`recovery-summary.json`](file:///A:/Event-Driven-Workload/reports/recovery-summary.json)):**
  - `R1` (503), `R2` (Timeout), `R3` (Malformed): all `3` recovered to `NORMAL`, cleared `Fallback=False`, and completed `75/75` unique jobs (`0` DLQ, `0` duplicates, `0` log retries). Mid-backlog restoration (`R3`) cleared fallback and resumed scaling in `9,201 ms`.

## 3. O2 Baseline vs. O3 Candidate Evaluation (`S1`–`S5`)

Sources: [`baseline-vs-candidate.csv`](file:///A:/Event-Driven-Workload/reports/baseline-vs-candidate.csv), [`ablation-results.csv`](file:///A:/Event-Driven-Workload/reports/ablation-results.csv), [`sensitivity-results.csv`](file:///A:/Event-Driven-Workload/reports/sensitivity-results.csv)

- **Head-to-Head (`O2_BASELINE` vs. `O3_CANDIDATE`, `10` vs `10` runs):**
  - Detection latency: `N/A` (undetected in O2) -> **`4,078.1 ms`** (`4,023..4,216 ms`) in O3.
  - Unsafe scaling decisions: reduced **`2.4 -> 0.5`** (`-1.9` decisions/run). Under `S5_FALSE_ZERO`, `O2_BASELINE` scaled to **`0` workers** (`9` unsafe decisions/run) and left **`42` unfinished jobs** in `R2`; `O3_CANDIDATE` never hit `0` workers (`min=1`) and lost **`0` jobs**, though it still incurred `1..4` unsafe decisions once the `30s` confirmation ceiling expired.
  - Completion & Throughput: mean completion time improved `199,822.7 ms -> 110,117.2 ms` (`0.35 -> 0.67 jobs/s`) with lower peak worker memory (`1,241.77 MB -> 808.61 MB`).
- **Ablation (`ABL-0..ABL-3`):**
  - `ABL-1` (KEDA fallback only, no adapter) detected `S1_503` at `10,137 ms` (`2.5x` slower than `ABL-3` at `4,022 ms`) and was completely blind to `S5_FALSE_ZERO` (`Unsafe=6`).
  - `ABL-2` (adapter only, no KEDA fallback, `min=0`) scaled down to `0` workers after the `30s` false-zero timeout (`Unsafe=5`, `221,679 ms`).
  - `ABL-3` (full O3 contribution) achieved `0` unsafe decisions on `S1_503` (`51,132 ms`) and `min=1..5` (`89,276 ms`) on `S5_FALSE_ZERO`.
- **Sensitivity (`QD=20/60/100`, `FT=1/1, 2/3, 4/5`):** `0` failed jobs and `0` unsafe decisions across all `6` runs (`detectMs` `4,017..4,107 ms`).

## 4. `NT-1..NT-5` & `AC-1..AC-4` Outcomes

- **`NT-1..NT-5` ([`negative-test-results.csv`](file:///A:/Event-Driven-Workload/reports/negative-test-results.csv)):** **`5/5 PASS`** (`45/45`, `75/75`, `100/100` unique jobs processed, `dlq=0`, `minWorkerSpec >= 1`).
- **`AC-1..AC-4` ([`acceptance-test-results.csv`](file:///A:/Event-Driven-Workload/reports/acceptance-test-results.csv)):** **`4/4 PASS`** (`detectMs=3121`, `fallbackMs=35085`, `minWorkers=5`, `workersConsumedDuringOutage=True`, `recoveryMs=12965`, `uniqueProcessed=65/65`, `dlq=0`).

## 5. Overall O5 Validation Discussion

Despite `4/4` acceptance passes and `5/5` negative campaign passes, the system is marked **`HELD — REQUIRES REVISION`** ([`o5-validation-report.md`](file:///A:/Event-Driven-Workload/reports/o5-validation-report.md)) due to the `F5` / `S5_FALSE_ZERO` `>30s` false-zero expiration (`KPI-1 = FAIL`) and pending `>=30`-sample HTTP latency/error benchmarks and dual-rater `KPI-2` sheets (`KPI-2..KPI-6 = INSUFFICIENT_EVIDENCE`).
