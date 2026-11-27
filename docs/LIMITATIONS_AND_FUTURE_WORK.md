# Limitations and Future Work

---

## 1. Known System Limitations

1. **Time-Bounded False-Zero Confirmation (`FALSE_ZERO_CONFIRMATION_POLLS = 15`, `~30s`):**
   - `MetricFreshnessValidator` treats sustained zero readings beyond `15` polls (`~30s`) as a confirmed empty queue because it has no secondary signal confirming whether Redis or workers are truly idle.
   - Observed in `F5` (`metric-failure-summary.json` -> `FAIL`, `NotTreatedAsValidZero=false`) and in `O3_CANDIDATE` `S5_FALSE_ZERO` (`1..4` unsafe decisions past `30s` in `baseline-vs-candidate.csv`).
2. **Incomplete Statistical Sample Sizes in KPI Suite (`KPI-2..KPI-6`):**
   - Prompt 9–11 runs focused on functional verification (`N=1` per condition) and omitted per-request HTTP latency/error logging; `O3` comparative trials used `N=2` repeats per scenario. Formal `>= 30` non-warmup HTTP trials per condition (`KPI-3`, `KPI-5`, `KPI-6`) and 2-rater `KPI-2` scoring sheets remain pending.
3. **Standby Compute Cost of Safe Floor (`minReplicaCount = 1`, `fallback.replicas = 2`):**
   - Preventing `0`-replica collapse keeps at least `1` warm worker pod running (`~183.7 MB` memory, `~0.6–6.0%` CPU in `D1`), sacrificing pure scale-to-zero cost savings at empty queues.
4. **JVM Cold-Start Delay on Rapid Scale-Up:**
   - Newly scheduled Spring Boot worker pods require `~20–35s` under multi-container Docker Desktop CPU contention (`531.13%` aggregate CPU in `D5`) before passing `/actuator/health/readiness`.
5. **Single-Instance Redis & Lack of `metrics-server`:**
   - Queue durability relies on single-pod `redis:7-alpine` without Sentinel/Cluster HA; CPU/memory metrics require containerd `crictl stats` because Docker Desktop Kubernetes omits `metrics-server`.
6. **External Independent Review Pending:**
   - [`reports/independent-review-checklist.md`](file:///A:/Event-Driven-Workload/reports/independent-review-checklist.md) has not yet been reviewed or signed by an external technical reviewer or academic supervisor.

## 2. Prioritized Future Work (To Lift O5 Hold)

1. **Out-of-Band Backlog Verification for Persistent False-Zero Anomalies:** Cross-check `worker-service /api/worker/stats` (`pendingJobs` / `inFlightJobs`) or read-only Redis `LLEN` before clearing `FALSE_ZERO_ANOMALY`, eliminating `F5` / `S5_FALSE_ZERO` timeouts permanently.
2. **Execute Full `>= 30`-Trial Latency & Error KPI Campaign:** Run `.\scripts\run-kpi-trials.ps1 -Phase o2-baseline -Execute` and `-Phase o3-final -Execute` once approved, ingest via `KpiBaselinePublisher`, and obtain formal 2-rater `KPI-2` scores.
3. **Redis High Availability & Native Image Tuning:** Deploy Redis Sentinel/persistence (`AOF`) and explore GraalVM / JVM CDS (`AppCDS`) to trim worker cold-start latency.
