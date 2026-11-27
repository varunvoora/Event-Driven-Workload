import React, { useState } from 'react';
import { CheckCircle2, Layers, RefreshCcw, RotateCcw } from 'lucide-react';
import MetricCard from '../components/MetricCard';
import StatusBadge from '../components/StatusBadge';
import QueueHistoryChart from '../charts/QueueHistoryChart';
import ScalingHistoryChart from '../charts/ScalingHistoryChart';
import { resetAllFaults } from '../services/api';

export default function RecoveryMonitoringPage({ overview, history, onRefreshNow }) {
  const [resetting, setResetting] = useState(false);

  const faultData = overview?.metricSource?.faultStatus?.data;
  const anyFaultActive = faultData
    ? Boolean(
        faultData.failureMode ||
          faultData.staleMode ||
          faultData.falseZeroMode ||
          faultData.malformedMode ||
          Number(faultData.artificialLatencyMs) > 0
      )
    : null;

  const msHealth = overview?.metricSource?.health;
  const adpStatus = overview?.reliabilityAdapter?.status;
  const k8s = overview?.kubernetes;
  const k8sAvail = Boolean(k8s?.available);
  const transitions = Array.isArray(overview?.reliabilityAdapter?.transitions)
    ? [...overview.reliabilityAdapter.transitions].reverse().slice(0, 10)
    : [];

  async function handleRestore() {
    setResetting(true);
    try {
      await resetAllFaults();
      await onRefreshNow();
    } finally {
      setResetting(false);
    }
  }

  return (
    <div className="space-y-5">
      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h3 className="text-sm font-semibold text-white">Recovery & Restoration Monitor</h3>
          <p className="text-xs text-slate-400">
            Tracks fault clearance, `SAFE_DEGRADED -&gt; RECOVERING -&gt; HEALTHY`, KEDA fallback deactivation, and queue drain.
          </p>
        </div>
        <button
          type="button"
          onClick={handleRestore}
          disabled={resetting}
          className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-emerald-600 hover:bg-emerald-500 disabled:opacity-60 text-xs font-medium text-white"
        >
          <RotateCcw className="w-3.5 h-3.5" />
          {resetting ? 'Restoring...' : 'Restore Metric Source'}
        </button>
      </div>

      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-5 gap-4">
        <MetricCard
          title="Fault Flags State"
          value={anyFaultActive === null ? null : anyFaultActive ? 'FAULT ACTIVE' : 'ALL CLEARED'}
          subtitle="From metric-source /api/fault/status"
          accent={anyFaultActive === false ? 'green' : anyFaultActive === true ? 'red' : 'default'}
        />
        <MetricCard
          title="Metric Source Recovery"
          value={msHealth?.reachable ? `HTTP ${msHealth.httpStatus} (${msHealth.data?.status || '?'})` : 'UNAVAILABLE'}
          subtitle={msHealth?.error || 'Live telemetry check'}
          icon={CheckCircle2}
        />
        <MetricCard
          title="Adapter Recovery"
          value={adpStatus?.mode ?? null}
          subtitle={adpStatus ? `State: ${adpStatus.state} | Successes: ${adpStatus.consecutiveSuccesses}` : 'Unavailable'}
          icon={RefreshCcw}
          badge={adpStatus ? <StatusBadge label={adpStatus.mode} /> : null}
        />
        <MetricCard
          title="KEDA & Worker Replicas"
          value={
            k8sAvail
              ? `${k8s.scaledObject?.fallbackActive ? 'FALLBACK' : 'NORMAL'} (${k8s.workerDeployment?.readyReplicas ?? 0}/${k8s.workerDeployment?.specReplicas ?? '?'})`
              : null
          }
          subtitle={k8sAvail ? `HPA Desired: ${k8s.hpa?.desiredReplicas ?? '?'}` : 'K8s API unavailable'}
        />
        <MetricCard
          title="Queue Processing Drain"
          value={overview?.producerStats?.currentQueueDepth ?? null}
          subtitle={`Worker pending: ${overview?.workerStats?.pendingJobs ?? 'N/A'} | Completed: ${overview?.workerStats?.completedJobs ?? 'N/A'}`}
          icon={Layers}
        />
      </div>

      <div className="grid grid-cols-1 xl:grid-cols-2 gap-5">
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">Post-Recovery Queue Drain</h3>
          <QueueHistoryChart data={history} />
        </div>
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">Worker Replica Recovery</h3>
          <ScalingHistoryChart data={history} />
        </div>
      </div>

      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <h3 className="text-sm font-semibold text-white mb-3">Recent Transition Audit Events</h3>
        {transitions.length === 0 ? (
          <div className="text-xs text-slate-500">No transition audit entries yet.</div>
        ) : (
          <div className="space-y-2">
            {transitions.map((t, idx) => (
              <div
                key={`${t.timestamp}-${idx}`}
                className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-navy-950 border border-slate-800/80 px-3 py-2 text-xs"
              >
                <div className="flex items-center gap-2">
                  <span className="font-mono text-slate-400">
                    {t.timestamp ? new Date(t.timestamp).toLocaleTimeString([], { hour12: false }) : ''}
                  </span>
                  <StatusBadge label={t.fromState} dot={false} />
                  <span className="text-slate-500">-&gt;</span>
                  <StatusBadge label={t.toState} dot={false} />
                </div>
                <div className="text-slate-300">{t.message}</div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
