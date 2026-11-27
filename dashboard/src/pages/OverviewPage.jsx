import React from 'react';
import {
  Activity,
  CheckCircle2,
  Cpu,
  Layers,
  Server,
  ShieldAlert,
} from 'lucide-react';
import MetricCard from '../components/MetricCard';
import ServiceCard from '../components/ServiceCard';
import StatusBadge from '../components/StatusBadge';
import UnavailableBanner from '../components/UnavailableBanner';
import WorkloadDemoPanel from '../components/WorkloadDemoPanel';
import QueueHistoryChart from '../charts/QueueHistoryChart';
import ScalingHistoryChart from '../charts/ScalingHistoryChart';

export default function OverviewPage({ overview, history, loading, onRefreshNow }) {
  if (loading && !overview) {
    return <div className="text-sm text-slate-400">Loading live telemetry...</div>;
  }

  const servicesObj = overview?.services || {};
  const serviceList = Object.values(servicesObj);
  const healthyCount = serviceList.filter((s) => s?.reachable && String(s?.status).toUpperCase() === 'UP').length;
  const unhealthyCount = serviceList.length - healthyCount;

  const producerStats = overview?.producerStats;
  const workerStats = overview?.workerStats;
  const adpStatus = overview?.reliabilityAdapter?.status;
  const k8s = overview?.kubernetes;
  const k8sAvail = Boolean(k8s?.available);

  const overallSystemStatus =
    serviceList.length === 0
      ? 'UNAVAILABLE'
      : unhealthyCount > 0 || adpStatus?.mode === 'DEGRADED'
      ? 'DEGRADED'
      : adpStatus?.mode === 'RECOVERING'
      ? 'RECOVERING'
      : 'HEALTHY';

  const kedaStateLabel = !k8sAvail
    ? 'UNAVAILABLE'
    : k8s?.scaledObject?.fallbackActive
    ? 'FALLBACK ACTIVE'
    : k8s?.scaledObject?.active
    ? 'ACTIVE'
    : k8s?.scaledObject?.ready
    ? 'READY'
    : 'NOT READY';

  return (
    <div className="space-y-5">
      {k8s && !k8sAvail && (
        <UnavailableBanner
          title="Kubernetes / KEDA Live Control-Plane Telemetry Unavailable"
          message={k8s.message || 'Kubernetes API unreachable in current runtime mode.'}
        />
      )}

      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-5 gap-4">
        <MetricCard
          title="Overall System Status"
          value={overallSystemStatus}
          subtitle={`${healthyCount}/${serviceList.length} services healthy`}
          icon={Server}
          accent={overallSystemStatus === 'HEALTHY' ? 'green' : 'amber'}
          badge={<StatusBadge label={overallSystemStatus} />}
        />
        <MetricCard
          title="Microservices"
          value={serviceList.length ? `${healthyCount} UP / ${unhealthyCount} ISSUE` : 'UNAVAILABLE'}
          subtitle="Producer, Worker, Redis, Metric, Adapter"
          icon={Cpu}
          accent={unhealthyCount === 0 && serviceList.length > 0 ? 'green' : 'red'}
        />
        <MetricCard
          title="Redis Queue Depth"
          value={producerStats?.currentQueueDepth ?? null}
          subtitle={
            workerStats
              ? `Pending: ${workerStats.pendingJobs ?? 'N/A'} | Completed: ${workerStats.completedJobs ?? 'N/A'}`
              : 'Worker stats unavailable'
          }
          icon={Layers}
          accent="blue"
        />
        <MetricCard
          title="Worker Replicas"
          value={
            k8sAvail
              ? `${k8s?.workerDeployment?.readyReplicas ?? 0} / ${k8s?.workerDeployment?.specReplicas ?? '?'}`
              : adpStatus?.observedReplicas ?? null
          }
          subtitle={
            k8sAvail
              ? `HPA Desired: ${k8s?.hpa?.desiredReplicas ?? 'N/A'} | KEDA: ${kedaStateLabel}`
              : 'Adapter estimate (K8s API disconnected)'
          }
          icon={Activity}
          badge={<StatusBadge label={kedaStateLabel} />}
        />
        <MetricCard
          title="Metric Reliability"
          value={adpStatus?.state ?? null}
          subtitle={adpStatus ? `Mode: ${adpStatus.mode} | Reason: ${adpStatus.failureReason}` : 'Adapter unavailable'}
          icon={ShieldAlert}
          accent={adpStatus?.mode === 'NORMAL' ? 'green' : adpStatus?.mode === 'RECOVERING' ? 'blue' : 'red'}
          badge={adpStatus ? <StatusBadge label={adpStatus.mode} /> : null}
        />
      </div>

      <WorkloadDemoPanel overview={overview} onRefreshNow={onRefreshNow} />

      <div className="grid grid-cols-1 xl:grid-cols-2 gap-5">
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <div className="flex items-center justify-between mb-3">
            <h3 className="text-sm font-semibold text-white">Live Queue Depth Telemetry</h3>
            <span className="text-xs text-slate-400">Redis vs Metric Source vs Adapter Effective</span>
          </div>
          <QueueHistoryChart data={history} />
        </div>

        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <div className="flex items-center justify-between mb-3">
            <h3 className="text-sm font-semibold text-white">Worker Scaling & HPA Trajectory</h3>
            <span className="text-xs text-slate-400">Spec vs Ready vs HPA Desired</span>
          </div>
          <ScalingHistoryChart data={history} />
        </div>
      </div>

      <div>
        <div className="flex items-center gap-2 mb-3">
          <CheckCircle2 className="w-4 h-4 text-sky-400" />
          <h3 className="text-sm font-semibold text-white">Service Health Overview</h3>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-5 gap-4">
          {serviceList.map((svc) => (
            <ServiceCard key={svc.name} service={svc} />
          ))}
        </div>
      </div>
    </div>
  );
}
