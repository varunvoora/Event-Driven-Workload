# Live Demonstration Script & Recording Checklists (5–10 Minutes)

- **Target Duration:** `7–8 minutes` (fits cleanly within a `5–10` minute presentation slot)
- **Rules:** Use only live cluster commands, actual application endpoints (`8081..8084` via port-forward), and observed metrics already recorded in [`reports/`](file:///A:/Event-Driven-Workload/reports/). Never claim or stage fabricated screenshots, logs, or approvals.

---

## Part A: Live terminal setup (30 seconds before presenting)

Open two PowerShell terminals at `A:\Event-Driven-Workload`:
- **Terminal 1 (Cluster Watch):**
  ```powershell
  kubectl get pods,scaledobject,hpa -n event-driven-workload -w
  ```
- **Terminal 2 (Port-Forwards + Live Commands):**
  ```powershell
  Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/workload-producer 8081:8080" -WindowStyle Hidden
  Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/metric-source 8082:8080" -WindowStyle Hidden
  Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/metric-reliability-adapter 8083:8080" -WindowStyle Hidden
  Start-Process kubectl -ArgumentList "port-forward -n event-driven-workload svc/worker-service 8084:8080" -WindowStyle Hidden
  Invoke-RestMethod http://localhost:8081/health; Invoke-RestMethod http://localhost:8083/api/reliability/status
  ```
  *(Ports `8081..8084` map directly to `workload-producer`, `metric-source`, `metric-reliability-adapter`, and `worker-service`.)*

---

## Part B: Timed 6-Scene Walkthrough (`7:30` total)

### Scene 1 — Healthy Idle Baseline & Normal Workload (`0:00 – 1:15`)
- **Action:** Show Terminal 1 (`worker-deployment 1/1`, `worker-scaledobject READY=True ACTIVE=False FALLBACK=False`) and run:
  ```powershell
  Invoke-RestMethod http://localhost:8081/api/jobs/stats
  Invoke-RestMethod http://localhost:8083/api/reliability/status
  .\scripts\run-load.ps1 -Count 45 -ProducerUrl http://localhost:8081 -SleepMs 2500
  ```
- **Narration Points:** Point out `minReplicaCount=1` idle floor (`1` ready worker even at `queueDepth=0`), Producer `RPUSH jobs`, and live queue ingestion (`45` jobs enqueued).

### Scene 2 — Queue-Based Scaling (`1:15 – 2:30`)
- **Action:** Poll live metrics during scale-up:
  ```powershell
  Invoke-RestMethod http://localhost:8082/api/v1/stats
  Invoke-RestMethod http://localhost:8083/api/v1/keda/queue-depth
  kubectl get hpa keda-hpa-worker-scaledobject -n event-driven-workload
  ```
- **Narration Points:** Highlight `effectiveQueueDepth` rising (`targetValue="10"`), KEDA flipping `Active=True`, and HPA scaling `worker-deployment` (`1 -> 4..5` replicas, matching measured `AC-1` peak `5` replicas).

### Scene 3 — Metric-Source Failure Injection (`2:30 – 3:45`)
- **Action:** While jobs remain in Redis (`~40–60` jobs; submit another batch of `60` if needed via `.\scripts\run-load.ps1 -Count 60 -ProducerUrl http://localhost:8081 -SleepMs 2800`), inject HTTP `503`:
  ```powershell
  .\scripts\inject-failure.ps1 -Mode 503 -MetricSourceUrl http://localhost:8082 -AdapterUrl http://localhost:8083
  ```
- **Narration Points:** Show `metric-source /health` returning `503` and the adapter transition inside `FAILURE_THRESHOLD=2` (`~3.1–4.1s` in measured runs) from `NORMAL -> DEGRADED_STALE -> SAFE_DEGRADED` (`HTTP 503` on `/api/v1/keda/queue-depth`, never coerced to `0`).

### Scene 4 — Safe Fallback Activation (`3:45 – 5:00`)
- **Action:** Inspect KEDA fallback & worker queue draining during blindness:
  ```powershell
  kubectl get scaledobject worker-scaledobject -n event-driven-workload
  kubectl logs -n keda deploy/keda-operator --tail=5
  kubectl exec -n event-driven-workload deploy/redis -- redis-cli LLEN jobs
  ```
- **Narration Points:** Highlight KEDA `FALLBACK=True` (after `3` scrapes), `keda-operator` log `"Suppressing error, using fallback metrics ... behavior=currentReplicasIfHigher"`, `worker-deployment` staying protected (`>= 2` fallback / `>= 1` floor), and workers continuing to drain `jobs` in Redis without metric access. Mention contrast vs. `O2_BASELINE` (`S5` zero-collapse left `42` unfinished jobs in `R2`).

### Scene 5 — Metric-Source Recovery (`5:00 – 6:15`)
- **Action:** Restore telemetry and inspect state transition audit history:
  ```powershell
  .\scripts\recover.ps1 -MetricSourceUrl http://localhost:8082 -AdapterUrl http://localhost:8083
  Invoke-RestMethod http://localhost:8083/api/reliability/transitions | Select-Object -Last 5
  ```
- **Narration Points:** Point out `SAFE_DEGRADED -> RECOVERING -> NORMAL (HEALTHY)` after `RECOVERY_SUCCESS_THRESHOLD=2` healthy polls and `/health` returning `200 UP`.

### Scene 6 — Normal Scaling Restoration & Honest Wrap-Up (`6:15 – 7:30`)
- **Action:** Confirm fallback clears, backlog reaches `0`, and HPA scales back down to `1`:
  ```powershell
  kubectl get scaledobject,hpa,deploy -n event-driven-workload
  kubectl exec -n event-driven-workload deploy/redis -- redis-cli LLEN jobs
  kubectl exec -n event-driven-workload deploy/redis -- redis-cli LLEN jobs:dlq
  ```
- **Closing Points:** Summarize actual verified pass rates (`AC-1..AC-4`: `4/4`, `NT-1..NT-5`: `5/5`, `51/51` unit tests) AND transparently state O5 limitations (`F5` >30s false-zero expiration causing `HELD — REQUIRES REVISION`, plus pending `>=30`-sample HTTP latency/error benchmarks and unreviewed checklist).

---

## Part C: Screenshot Checklist (Capture Live — Never Fabricate)

- [ ] **Shot 1 — Baseline Cluster Health:** Output of `kubectl get deploy,svc,pods,scaledobject,hpa -n event-driven-workload` showing `1/1 Ready`, `READY=True`, `FALLBACK=False`.
- [ ] **Shot 2 — Normal Scale-Up (`AC-1`):** `worker-deployment` scaling `1 -> 5` alongside `GET /api/jobs/stats` and `GET /api/v1/keda/queue-depth`.
- [ ] **Shot 3 — Failure Detection (`AC-2`):** `POST /api/fault/enable` + `GET /api/reliability/status` showing `mode=DEGRADED`, `state=SAFE_DEGRADED`, `failureReason=HTTP_ERROR`.
- [ ] **Shot 4 — KEDA Fallback & Live Drain (`AC-3`):** `kubectl get scaledobject` (`FALLBACK=True`) + `keda-operator` `"Suppressing error, using fallback metrics"` log + decreasing `redis-cli LLEN jobs`.
- [ ] **Shot 5 — Recovery & Audit Trail (`AC-4`):** `GET /api/reliability/transitions` showing `NORMAL -> DEGRADED_STALE -> SAFE_DEGRADED -> RECOVERING -> NORMAL` and `FALLBACK=False`.
- [ ] **Shot 6 — Clean Drain & Verification Summary:** `LLEN jobs = 0`, `LLEN jobs:dlq = 0`, `worker-deployment = 1/1`, plus [`reports/o5-validation-report.md`](file:///A:/Event-Driven-Workload/reports/o5-validation-report.md).

---

## Part D: Demonstration Recording Checklist

- [ ] Clean Redis queue (`FLUSHDB`), fault state (`POST /api/fault/reset`), and `1/1` worker floor verified before pressing record.
- [ ] Font size `>= 14pt` in terminals; `workspace/reports/` files easily readable.
- [ ] Live terminal clock/timestamps visible to match transition timing narration.
- [ ] All 4 port-forwards active (`8081..8084`) and tested silently off-camera prior to recording.
- [ ] Final recording reviewed end-to-end to ensure every spoken number matches observed `reports/` outputs (`4/4` AC, `5/5` NT, `F5` limitation acknowledged).
