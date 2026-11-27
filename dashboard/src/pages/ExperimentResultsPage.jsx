import React from 'react';
import StatusBadge from '../components/StatusBadge';
import UnavailableBanner from '../components/UnavailableBanner';
import ExperimentComparisonChart from '../charts/ExperimentComparisonChart';

function buildScenarioChartData(rows) {
  if (!Array.isArray(rows) || rows.length === 0) return { completionData: [], unsafeData: [] };
  const grouped = {};
  for (const r of rows) {
    const sc = r.ScenarioId;
    if (!grouped[sc]) grouped[sc] = { o2Comp: [], o3Comp: [], o2Unsafe: [], o3Unsafe: [] };
    if (r.Configuration === 'O2_BASELINE') {
      if (r.JobCompletionTimeMs) grouped[sc].o2Comp.push(Number(r.JobCompletionTimeMs) / 1000);
      if (r.UnsafeScalingDecisions !== '') grouped[sc].o2Unsafe.push(Number(r.UnsafeScalingDecisions));
    } else if (r.Configuration === 'O3_CANDIDATE') {
      if (r.JobCompletionTimeMs) grouped[sc].o3Comp.push(Number(r.JobCompletionTimeMs) / 1000);
      if (r.UnsafeScalingDecisions !== '') grouped[sc].o3Unsafe.push(Number(r.UnsafeScalingDecisions));
    }
  }
  const avg = (arr) => (arr.length ? Number((arr.reduce((a, b) => a + b, 0) / arr.length).toFixed(2)) : null);
  const scenarios = Object.keys(grouped);
  return {
    completionData: scenarios.map((sc) => ({
      scenario: sc,
      o2: avg(grouped[sc].o2Comp),
      o3: avg(grouped[sc].o3Comp),
    })),
    unsafeData: scenarios.map((sc) => ({
      scenario: sc,
      o2: avg(grouped[sc].o2Unsafe),
      o3: avg(grouped[sc].o3Unsafe),
    })),
  };
}

export default function ExperimentResultsPage({ reports, reportsError }) {
  if (reportsError) {
    return <UnavailableBanner title="Failed Loading Stored Reports" message={reportsError} />;
  }
  if (!reports) {
    return <div className="text-sm text-slate-400">Loading stored experimental results from reports directory...</div>;
  }

  const metricFailures = reports.metricFailures || [];
  const acceptanceTests = reports.acceptanceTests || [];
  const negativeTests = reports.negativeTests || [];
  const kpiResults = reports.kpiO2Results || [];
  const { completionData, unsafeData } = buildScenarioChartData(reports.baselineVsCandidate);

  return (
    <div className="space-y-6">
      <div className="grid grid-cols-1 xl:grid-cols-2 gap-5">
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <ExperimentComparisonChart
            title="O2 vs O3: Mean Job Completion Time (Seconds, Lower Better)"
            data={completionData}
          />
        </div>
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <ExperimentComparisonChart
            title="O2 vs O3: Mean Unsafe Scaling Decisions per Run (Lower Better)"
            data={unsafeData}
          />
        </div>
      </div>

      {/* KPI Results */}
      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <h3 className="text-sm font-semibold text-white mb-3">
          KPI Evaluation Summary (`reports/kpi/o2-baseline/kpi-results.json`)
        </h3>
        {kpiResults.length === 0 ? (
          <div className="text-xs text-slate-500">No KPI results found on server.</div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-xs text-left">
              <thead className="text-slate-400 border-b border-slate-800">
                <tr>
                  <th className="py-2 pr-3">KPI</th>
                  <th className="py-2 pr-3">Status</th>
                  <th className="py-2 pr-3">Measured Value</th>
                  <th className="py-2 pr-3">Samples</th>
                  <th className="py-2">Summary / Limitation</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/70">
                {kpiResults.map((k) => (
                  <tr key={k.kpiId}>
                    <td className="py-2 pr-3 font-mono text-slate-200">{k.kpiId}</td>
                    <td className="py-2 pr-3">
                      <StatusBadge label={k.status} />
                    </td>
                    <td className="py-2 pr-3 text-slate-200">
                      {k.primaryValue !== null && k.primaryValue !== undefined
                        ? `${k.primaryValue} ${k.primaryUnit || ''}`
                        : 'MISSING (null)'}
                    </td>
                    <td className="py-2 pr-3 text-slate-300">{k.measuredTrials}</td>
                    <td className="py-2 text-slate-400">
                      {k.summary} {k.limitations ? `— ${k.limitations}` : ''}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* F1-F5 Failure Experiment Results */}
      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <h3 className="text-sm font-semibold text-white mb-3">
          F1–F5 Metric-Source Failure Experiment Results (`metric-failure-summary.json`)
        </h3>
        <div className="overflow-x-auto">
          <table className="w-full text-xs text-left">
            <thead className="text-slate-400 border-b border-slate-800">
              <tr>
                <th className="py-2 pr-3">ID</th>
                <th className="py-2 pr-3">Fault Condition</th>
                <th className="py-2 pr-3">Fallback Seen</th>
                <th className="py-2 pr-3">Not Treated Zero</th>
                <th className="py-2 pr-3">Min/Max Workers</th>
                <th className="py-2 pr-3">Completed</th>
                <th className="py-2">Result</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800/70">
              {metricFailures.map((f) => (
                <tr key={f.TestId}>
                  <td className="py-2 pr-3 font-mono text-white">{f.TestId}</td>
                  <td className="py-2 pr-3 text-slate-300">{f.FaultCondition}</td>
                  <td className="py-2 pr-3">{String(f.SawKedaFallback)}</td>
                  <td className="py-2 pr-3">{String(f.NotTreatedAsValidZero)}</td>
                  <td className="py-2 pr-3">{f.MinWorkerReplicas} / {f.MaxWorkerReplicas}</td>
                  <td className="py-2 pr-3">{f.TotalProcessedUnique} (DLQ {f.DlqCount})</td>
                  <td className="py-2">
                    <StatusBadge label={f.AllSafetyConditionsPassed ? 'PASS' : 'FAIL'} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      {/* AC-1..AC-4 and NT-1..NT-5 */}
      <div className="grid grid-cols-1 xl:grid-cols-2 gap-5">
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">
            O4 Acceptance Tests (`AC-1..AC-4`)
          </h3>
          <div className="space-y-2.5">
            {acceptanceTests.map((ac) => (
              <div key={ac.TestId} className="rounded-lg bg-navy-950 border border-slate-800 p-3 text-xs space-y-1">
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-white">{ac.TestId}: {ac.TestName}</span>
                  <StatusBadge label={ac.Status} />
                </div>
                <div className="text-slate-400">Actual: {ac.ActualResult}</div>
              </div>
            ))}
          </div>
        </div>

        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">
            Negative Test Campaign (`NT-1..NT-5`)
          </h3>
          <div className="space-y-2.5">
            {negativeTests.map((nt) => (
              <div key={nt.TestId} className="rounded-lg bg-navy-950 border border-slate-800 p-3 text-xs space-y-1">
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-white">{nt.TestId}: {nt.Scenario}</span>
                  <StatusBadge label={nt.Result} />
                </div>
                <div className="text-slate-400">Actual: {nt.ActualOutput}</div>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
