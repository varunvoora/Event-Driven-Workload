import React, { useState } from 'react';
import { FlaskConical, Play, RotateCcw, Send, Square } from 'lucide-react';
import MetricCard from '../components/MetricCard';
import StatusBadge from '../components/StatusBadge';
import { resetAllFaults, submitWorkloadBatch, triggerFault } from '../services/api';

const FAULTS = [
  {
    id: '503',
    code: 'F1',
    name: 'HTTP 503 Metric-Source Failure',
    flagKey: 'failureMode',
    endpointEnable: 'POST /api/fault/enable',
    endpointDisable: 'POST /api/fault/disable',
    description: 'Simulates an unreachable or failing upstream metric exporter returning HTTP 503 Service Unavailable.',
  },
  {
    id: 'latency',
    code: 'F2',
    name: 'Metric Timeout (3500ms > 1500ms)',
    flagKey: 'artificialLatencyMs',
    endpointEnable: 'POST /failure/latency {latencyMs: 3500}',
    endpointDisable: 'POST /failure/latency/reset',
    description: 'Injects 3500ms response latency exceeding adapter 1500ms and KEDA 2s request timeouts.',
  },
  {
    id: 'malformed',
    code: 'F3',
    name: 'Malformed JSON Metric Response',
    flagKey: 'malformedMode',
    endpointEnable: 'POST /failure/malformed/enable',
    endpointDisable: 'POST /failure/malformed/disable',
    description: 'Forces /metrics/queue-depth and /api/v1/stats to emit truncated/unparseable JSON payloads.',
  },
  {
    id: 'stale',
    code: 'F4',
    name: 'Stale Metric Response (60s Age)',
    flagKey: 'staleMode',
    endpointEnable: 'POST /failure/stale/enable {staleAgeSeconds: 60}',
    endpointDisable: 'POST /failure/stale/disable',
    description: 'Freezes timestamp 60s behind current UTC (> 10s staleness threshold) with frozen sequence.',
  },
  {
    id: 'false-zero',
    code: 'F5',
    name: 'False-Zero Metric Response',
    flagKey: 'falseZeroMode',
    endpointEnable: 'POST /failure/false-zero/enable',
    endpointDisable: 'POST /failure/false-zero/disable',
    description: 'Forces metric-source to report queueDepth=0 with HTTP 200 even when Redis contains queued jobs.',
  },
];

export default function FaultInjectionLabPage({ overview, onRefreshNow }) {
  const [busyKey, setBusyKey] = useState(null);
  const [lastActionResult, setLastActionResult] = useState(null);

  const faultSnapshot = overview?.metricSource?.faultStatus?.data;
  const adpStatus = overview?.reliabilityAdapter?.status;
  const k8s = overview?.kubernetes;
  const k8sAvail = Boolean(k8s?.available);

  async function runFaultAction(faultId, action) {
    setBusyKey(`${faultId}-${action}`);
    try {
      const res = await triggerFault(faultId, action);
      setLastActionResult(res);
      await onRefreshNow();
    } catch (err) {
      setLastActionResult({ ok: false, fault: faultId, action, error: err?.message || 'Action failed' });
    } finally {
      setBusyKey(null);
    }
  }

  async function handleResetAll() {
    setBusyKey('reset-all');
    try {
      const res = await resetAllFaults();
      setLastActionResult(res);
      await onRefreshNow();
    } catch (err) {
      setLastActionResult({ ok: false, fault: 'reset', error: err?.message || 'Reset failed' });
    } finally {
      setBusyKey(null);
    }
  }

  async function handleSeedBacklog() {
    setBusyKey('seed-backlog');
    try {
      const res = await submitWorkloadBatch({ count: 50, jobType: 'fault-lab-demo', sleepMs: 2800 });
      setLastActionResult(res);
      await onRefreshNow();
    } finally {
      setBusyKey(null);
    }
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <div>
          <h3 className="text-sm font-semibold text-white">Controlled Fault Injection Actions</h3>
          <p className="text-xs text-slate-400">
            Reuses actual backend contracts on `metric-source` via `/api/dashboard/faults/*` proxy.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            disabled={busyKey !== null}
            onClick={handleSeedBacklog}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-sky-600 hover:bg-sky-500 disabled:opacity-60 text-xs font-medium text-white"
          >
            <Send className="w-3.5 h-3.5" />
            Submit 50-Job Backlog
          </button>
          <button
            type="button"
            disabled={busyKey !== null}
            onClick={handleResetAll}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 disabled:opacity-60 text-xs font-medium text-white"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Reset All Faults
          </button>
        </div>
      </div>

      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <MetricCard
          title="Redis Queue (Producer)"
          value={overview?.producerStats?.currentQueueDepth ?? null}
          subtitle="True backlog independent of metric faults"
        />
        <MetricCard
          title="Adapter State"
          value={adpStatus?.state ?? null}
          subtitle={adpStatus ? `Mode: ${adpStatus.mode} | Reason: ${adpStatus.failureReason}` : 'Unavailable'}
          badge={adpStatus ? <StatusBadge label={adpStatus.mode} /> : null}
        />
        <MetricCard
          title="KEDA Fallback State"
          value={k8sAvail ? (k8s.scaledObject?.fallbackActive ? 'FALLBACK ACTIVE' : 'INACTIVE') : null}
          subtitle={k8sAvail ? `Trigger fails: ${k8s.scaledObject?.metricFailureCount ?? 0}` : 'K8s telemetry unavailable'}
          badge={k8sAvail ? <StatusBadge label={k8s.scaledObject?.fallbackActive ? 'FALLBACK' : 'NORMAL'} tone={k8s.scaledObject?.fallbackActive ? 'amber' : 'green'} /> : null}
        />
        <MetricCard
          title="Worker Replicas"
          value={k8sAvail ? `${k8s.workerDeployment?.readyReplicas ?? 0} / ${k8s.workerDeployment?.specReplicas ?? '?'}` : null}
          subtitle={k8sAvail ? `HPA Desired: ${k8s.hpa?.desiredReplicas ?? '?'}` : 'Unavailable'}
        />
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
        {FAULTS.map((f) => {
          const rawFlag = faultSnapshot ? faultSnapshot[f.flagKey] : null;
          const active = typeof rawFlag === 'number' ? rawFlag > 0 : Boolean(rawFlag);
          return (
            <div key={f.id} className="rounded-xl bg-navy-900/90 border border-slate-800 p-4 flex flex-col justify-between gap-4">
              <div>
                <div className="flex items-center justify-between gap-2">
                  <span className="inline-flex items-center gap-1.5 text-xs font-mono text-sky-300">
                    <FlaskConical className="w-3.5 h-3.5" /> {f.code}
                  </span>
                  <StatusBadge
                    label={faultSnapshot ? (active ? 'FAULT ACTIVE' : 'INACTIVE') : 'UNKNOWN'}
                    tone={!faultSnapshot ? 'slate' : active ? 'red' : 'green'}
                  />
                </div>
                <h4 className="text-sm font-semibold text-white mt-2">{f.name}</h4>
                <p className="text-xs text-slate-400 mt-1">{f.description}</p>
                <div className="mt-2 text-[11px] font-mono text-slate-500 space-y-0.5">
                  <div>{f.endpointEnable}</div>
                  <div>{f.endpointDisable}</div>
                </div>
              </div>

              <div className="flex gap-2">
                <button
                  type="button"
                  disabled={busyKey !== null}
                  onClick={() => runFaultAction(f.id, 'enable')}
                  className="flex-1 inline-flex items-center justify-center gap-1.5 px-3 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-500 disabled:opacity-60 text-xs font-medium text-white"
                >
                  <Play className="w-3 h-3" /> Enable Fault
                </button>
                <button
                  type="button"
                  disabled={busyKey !== null}
                  onClick={() => runFaultAction(f.id, 'disable')}
                  className="flex-1 inline-flex items-center justify-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-700 hover:bg-slate-600 disabled:opacity-60 text-xs font-medium text-white"
                >
                  <Square className="w-3 h-3" /> Disable Fault
                </button>
              </div>
            </div>
          );
        })}
      </div>

      {lastActionResult && (
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-2">Actual Backend Response</h3>
          <pre className="rounded-lg bg-navy-950 border border-slate-800 p-3 text-xs text-slate-300 overflow-x-auto max-h-64">
            {JSON.stringify(lastActionResult, null, 2)}
          </pre>
        </div>
      )}
    </div>
  );
}
