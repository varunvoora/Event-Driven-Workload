import React from 'react';
import { Clock, ShieldAlert, ShieldCheck, Activity } from 'lucide-react';
import MetricCard from '../components/MetricCard';
import StatusBadge from '../components/StatusBadge';

export default function MetricReliabilityPage({ overview }) {
  const msStats = overview?.metricSource?.stats;
  const msHealth = overview?.metricSource?.health;
  const adp = overview?.reliabilityAdapter;
  const adpStatus = adp?.status;
  const transitions = Array.isArray(adp?.transitions) ? [...adp.transitions].reverse() : [];
  const k8s = overview?.kubernetes;

  const isMetricValid =
    msStats?.reachable &&
    msStats?.httpStatus === 200 &&
    msStats?.data != null &&
    adpStatus?.failureReason === 'NONE';

  return (
    <div className="space-y-5">
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <MetricCard
          title="Metric Source HTTP Status"
          value={msStats?.reachable ? `HTTP ${msStats.httpStatus}` : 'UNAVAILABLE'}
          subtitle={msHealth?.error || `Health: ${msHealth?.data?.status || msHealth?.httpStatus || 'N/A'} (${msStats?.latencyMs ?? '?'} ms)`}
          icon={Activity}
          accent={msStats?.httpStatus === 200 && msHealth?.httpStatus === 200 ? 'green' : 'red'}
        />
        <MetricCard
          title="Metric Validity & Freshness"
          value={adpStatus ? (isMetricValid ? 'VALID & FRESH' : `INVALID (${adpStatus.failureReason})`) : null}
          subtitle={
            msStats?.data
              ? `Seq: ${msStats.data.sequenceNumber ?? 'N/A'} | Stale flag: ${String(msStats.data.simulatedStale)}`
              : msStats?.error || 'Non-JSON / unavailable'
          }
          icon={ShieldCheck}
          accent={isMetricValid ? 'green' : 'amber'}
        />
        <MetricCard
          title="Adapter Reliability State"
          value={adpStatus?.state ?? null}
          subtitle={adpStatus ? `Mode: ${adpStatus.mode} | Consec fails: ${adpStatus.consecutiveFailures}` : 'Adapter unavailable'}
          icon={ShieldAlert}
          badge={adpStatus ? <StatusBadge label={adpStatus.mode} /> : null}
        />
        <MetricCard
          title="Last Healthy Retrieval"
          value={adpStatus?.lastHealthyAt ? new Date(adpStatus.lastHealthyAt).toLocaleTimeString([], { hour12: false }) : null}
          subtitle={`KEDA Fallback: ${k8s?.available ? (k8s.scaledObject?.fallbackActive ? 'ACTIVE' : 'INACTIVE') : 'K8s API disconnected'}`}
          icon={Clock}
        />
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-5">
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">Policy Thresholds</h3>
          <dl className="space-y-2 text-xs">
            {adp?.policyConfig &&
              Object.entries(adp.policyConfig).map(([k, v]) => (
                <div key={k} className="flex justify-between gap-2 border-b border-slate-800/70 pb-1.5">
                  <dt className="text-slate-400 font-mono">{k}</dt>
                  <dd className="text-slate-200 font-semibold">{String(v)}</dd>
                </div>
              ))}
          </dl>
        </div>

        <div className="lg:col-span-2 rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">
            Recorded State Transitions (`GET /api/reliability/transitions`)
          </h3>
          {transitions.length === 0 ? (
            <div className="text-xs text-slate-500">No transitions recorded yet since adapter startup.</div>
          ) : (
            <div className="overflow-x-auto max-h-80 overflow-y-auto">
              <table className="w-full text-xs text-left">
                <thead className="text-slate-400 border-b border-slate-800">
                  <tr>
                    <th className="py-2 pr-3">Time</th>
                    <th className="py-2 pr-3">Transition</th>
                    <th className="py-2 pr-3">Reason</th>
                    <th className="py-2 pr-3">Raw / Eff Depth</th>
                    <th className="py-2">Message</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800/70">
                  {transitions.map((t, idx) => (
                    <tr key={`${t.timestamp}-${idx}`}>
                      <td className="py-2 pr-3 font-mono text-slate-400 whitespace-nowrap">
                        {t.timestamp ? new Date(t.timestamp).toLocaleTimeString([], { hour12: false }) : 'N/A'}
                      </td>
                      <td className="py-2 pr-3 whitespace-nowrap">
                        <StatusBadge label={t.fromState} dot={false} /> {'->'}{' '}
                        <StatusBadge label={t.toState} dot={false} />
                      </td>
                      <td className="py-2 pr-3 font-mono text-amber-300">{t.failureReason}</td>
                      <td className="py-2 pr-3 text-slate-300">
                        {t.rawQueueDepth ?? 'null'} / {t.effectiveQueueDepth}
                      </td>
                      <td className="py-2 text-slate-300">{t.message}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
