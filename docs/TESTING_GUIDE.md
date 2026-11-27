# Testing Guide — Unit, Integration, Negative, Acceptance & KPI Suites

---

## 1. Unit Tests Across All 8 Maven Modules (`51` Tests)

Run all module Surefire unit tests offline:
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o test"
```
Latest verified unit counts (`0` failures, `0` errors, `0` skipped):
- `reliability-core`: `6` (`OperationalModeTest`, `ReliabilityStateMachineTest`, `ScalingPolicyCalculatorTest`)
- `workload-producer`: `10` (`JobControllerTest`, `RedisJobQueueRepositoryTest`, `WorkloadProducerServiceTest`)
- `worker-service`: `9` (`JobIdempotencyServiceTest`, `NegativeConcurrencyRetryTest`, `RedisJobConsumerTest`, `WorkerStatusControllerTest`)
- `metric-source`: `8` (`MetricSourceControllerTest`, `MetricSourceServiceTest`, `MetricSourceStateTest`)
- `metric-reliability-adapter`: `5` (`ManagedScalingTargetGatewayTest`, `ReliabilityAdapterControllerTest`, `ReliabilityMonitorServiceTest`, `RestClientMetricSourceClientTest`)
- `negative-test-campaign`: `5` (`NegativeTestCampaignTest`)
- `kpi-evaluation`: `8` (`Kpi2RubricTest`, `KpiEvaluatorAndReportTest`, `O2BaselineAssemblyTest`, `StatisticalSummaryCalculatorTest`)

## 2. Live Kubernetes Negative Test Campaign (`NT-1` to `NT-5`)

Executes [`KubernetesNegativeCampaignSuiteIT`](file:///A:/Event-Driven-Workload/negative-test-campaign/src/test/java/com/eventdriven/workload/negativetest/KubernetesNegativeCampaignSuiteIT.java) against the live `docker-desktop` cluster:
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
cmd /c "C:\apache-maven-3.9.16\bin\mvn.cmd -o -pl negative-test-campaign -Dk8s.it=true test"
```
Outputs: [`reports/negative-test-results.csv`](file:///A:/Event-Driven-Workload/reports/negative-test-results.csv), [`reports/negative-test-summary.md`](file:///A:/Event-Driven-Workload/reports/negative-test-summary.md), [`reports/nt-1-to-nt-5-execution.log`](file:///A:/Event-Driven-Workload/reports/nt-1-to-nt-5-execution.log).

## 3. O4 Acceptance & Integration Campaign (`AC-1` to `AC-4`)

```powershell
.\scripts\run-o4-acceptance.ps1
```
Verifies live endpoints, Actuator metrics (`53` metrics/service), pod logs, and tests `AC-1..AC-4`, saving [`reports/acceptance-test-results.csv`](file:///A:/Event-Driven-Workload/reports/acceptance-test-results.csv) and [`reports/o4-telemetry-snapshot.json`](file:///A:/Event-Driven-Workload/reports/o4-telemetry-snapshot.json).

## 4. O3 Comparative Evaluation & Report Generation

```powershell
# Baseline vs Candidate + Ablation + Sensitivity on live cluster:
.\scripts\run-o3-evaluation.ps1 -Suite all
.\scripts\generate-o3-report.ps1
```
Outputs: `baseline-vs-candidate.csv`, `ablation-results.csv`, `sensitivity-results.csv`, `o3-experimental-analysis.md`.

## 5. KPI Evaluation & Statistical Runner (`kpi-evaluation`)

```powershell
# Publish O2 ledger + frozen KPI-2 rubric + O2-vs-O3 comparison report:
$jars = Get-ChildItem "$env:USERPROFILE\.m2\repository\com\fasterxml\jackson" -Recurse -Filter "*.jar" | Where-Object { $_.Name -match "^jackson-(databind|core|annotations|datatype-jsr310)-2\." -and $_.Name -notmatch "(sources|javadoc)" } | ForEach-Object { $_.FullName }
$cp = (@("kpi-evaluation\target\classes", "reliability-core\target\classes") + $jars) -join ";"
& "C:\Program Files\Java\jdk-21\bin\java.exe" -cp $cp com.eventdriven.workload.kpi.baseline.KpiBaselinePublisher reports

# Dry-run statistical trial script (>=30 HTTP trials + >=3 repeats/condition):
.\scripts\run-kpi-trials.ps1 -Phase o3-final
```
