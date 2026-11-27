import React from 'react';
import { Activity, AlertTriangle, ArrowUpDown, Cpu } from 'lucide-react';
import MetricCard from '../components/MetricCard';
import StatusBadge from '../components/StatusBadge';
import UnavailableBanner from '../components/UnavailableBanner';
import ScalingHistoryChart from '../charts/ScalingHistoryChart';

export default function KedaAutoscalingPage({ overview, history }) {
  const k8s = overview?.kubernetes;
  const k8sAvail = Boolean(k8s?.available);
  const so = k8s?.scaledObject;
  const hpa = k8s?.hpa;
  const dep = k8s?.workerDeployment;

  return (
    <div className="space-y-5">
      {!k8sAvail && (
        <UnavailableBanner
          title="Live Kubernetes KEDA / HPA API Unavailable"
          message={k8s?.message || 'Run in Kubernetes with RBAC or start kubectl proxy to inspect live ScaledObject and HPA.'}
        />
      )}

      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <MetricCard
          title="Current / Ready Workers"
          value={k8sAvail ? `${dep?.specReplicas ?? '?'} spec / ${dep?.readyReplicas ?? 0} ready` : null}
          subtitle={k8sAvail ? `HPA Current: ${hpa?.currentReplicas ?? 'N/A'}` : 'Kubernetes telemetry disconnected'}
          icon={Cpu}
        />
        <MetricCard
          title="HPA Desired Replicas"
          value={k8sAvail ? hpa?.desiredReplicas ?? null : null}
          subtitle={k8sAvail ? `Bounds: min ${hpa?.minReplicas ?? '?'} .. max ${hpa?.maxReplicas ?? '?'}` : 'Unavailable'}
          icon={ArrowUpDown}
          accent="blue"
        />
        <MetricCard
          title="ScaledObject Readiness"
          value={k8sAvail ? (so?.ready ? 'READY' : 'NOT READY') : null}
          subtitle={k8sAvail ? `Active: ${String(so?.active)} | Metric health: ${so?.metricHealthStatus || 'N/A'}` : 'Unavailable'}
          icon={Activity}
          badge={k8sAvail ? <StatusBadge label={so?.ready ? 'READY' : 'ERROR'} /> : null}
        />
        <MetricCard
          title="KEDA Fallback Status"
          value={k8sAvail ? (so?.fallbackActive ? 'ACTIVE (FALLBACK)' : 'INACTIVE (NORMAL)') : null}
          subtitle={
            k8sAvail
              ? `Policy: >= ${so?.fallback?.replicas ?? '?'} pods after ${so?.fallback?.failureThreshold ?? '?'} fails (${so?.fallback?.behavior || ''})`
              : 'Unavailable'
          }
          icon={AlertTriangle}
          accent={k8sAvail ? (so?.fallbackActive ? 'amber' : 'green') : 'default'}
          badge={k8sAvail ? <StatusBadge label={so?.fallbackActive ? 'FALLBACK' : 'NORMAL'} tone={so?.fallbackActive ? 'amber' : 'green'} /> : null}
        />
      </div>

      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <h3 className="text-sm font-semibold text-white mb-3">Scaling History (Spec vs Ready vs HPA Desired)</h3>
        <ScalingHistoryChart data={history} />
      </div>

      {k8sAvail && (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
          <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
            <h3 className="text-sm font-semibold text-white mb-3">KEDA ScaledObject Conditions (`worker-scaledobject`)</h3>
            <pre className="rounded-lg bg-navy-950 border border-slate-800 p-3 text-xs text-slate-300 overflow-x-auto max-h-64">
              {JSON.stringify(so?.conditions, null, 2)}
            </pre>
          </div>
          <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
            <h3 className="text-sm font-semibold text-white mb-3">HPA Conditions (`keda-hpa-worker-scaledobject`)</h3>
            <pre className="rounded-lg bg-navy-950 border border-slate-800 p-3 text-xs text-slate-300 overflow-x-auto max-h-64">
              {JSON.stringify(hpa?.conditions, null, 2)}
            </pre>
          </div>
        </div>
      )}
    </div>
  );
}
