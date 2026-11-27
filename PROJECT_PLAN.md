# Event-Driven Workload — Project Plan

> Canonical documentation now resides at [`docs/PROJECT_PLAN.md`](file:///A:/Event-Driven-Workload/docs/PROJECT_PLAN.md).

## Objective
Design, build, test, evaluate (`O1`–`O5`), and document a Java 21 + Spring Boot event-driven microservice autoscaling reliability architecture on Docker Desktop Kubernetes (`v1.36.1`) and KEDA `2.21.0` without modifying KEDA source code.

## Modules (`8` Maven Modules)
1. `reliability-core` — State machine (`NORMAL`, `DEGRADED`, `RECOVERING`), freshness/false-zero validator, safe scaling calculator.
2. `workload-producer` — REST producer (`POST /api/jobs`, `/api/jobs/batch`, `/api/jobs/stats`) -> Redis `jobs`.
3. `worker-service` — Concurrent `BLPOP` Redis consumer with atomic `SETNX` idempotency, retries (`3`), DLQ (`jobs:dlq`).
4. `metric-source` — Redis `LLEN` exporter (`/metrics/queue-depth`, `/api/v1/stats`) + fault-injection APIs (`503`, latency, malformed, stale, false-zero).
5. `metric-reliability-adapter` — Poller, reliability controller, transition audit log, KEDA `/api/v1/keda/queue-depth`.
6. `negative-test-campaign` — Automated JUnit 5 & live cluster `NT-1..NT-5` suite.
7. `kpi-evaluation` — `KPI-1..KPI-6` framework and SHA-256 frozen `KPI2-RUBRIC-v1.0.0`.
8. Parent POM `event-driven-workload`.

See [`docs/PROJECT_PLAN.md`](file:///A:/Event-Driven-Workload/docs/PROJECT_PLAN.md) and [`reports/o5-validation-report.md`](file:///A:/Event-Driven-Workload/reports/o5-validation-report.md) for full details.
