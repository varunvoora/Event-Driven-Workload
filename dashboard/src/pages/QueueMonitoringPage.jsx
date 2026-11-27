import React from 'react';
import { CheckCircle2, Layers, Send, Timer } from 'lucide-react';
import MetricCard from '../components/MetricCard';
import StatusBadge from '../components/StatusBadge';
import WorkloadDemoPanel from '../components/WorkloadDemoPanel';
import QueueHistoryChart from '../charts/QueueHistoryChart';

export default function QueueMonitoringPage({ overview, history, onRefreshNow }) {
  const producerStats = overview?.producerStats;
  const workerStats = overview?.workerStats;

  return (
    <div className="space-y-5">
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <MetricCard
          title="Current Redis Depth"
          value={producerStats?.currentQueueDepth ?? null}
          subtitle={`Queue Key: ${producerStats?.queueKey ?? 'jobs'}`}
          icon={Layers}
          accent="blue"
          badge={producerStats?.redisStatus ? <StatusBadge label={`Redis ${producerStats.redisStatus}`} tone="green" /> : null}
        />
        <MetricCard
          title="Jobs Produced (Pod Lifetime)"
          value={producerStats?.totalJobsSubmitted ?? null}
          subtitle="From workload-producer /api/jobs/stats"
          icon={Send}
        />
        <MetricCard
          title="Jobs Pending / In-Flight"
          value={workerStats?.pendingJobs ?? null}
          subtitle={`Active threads/in-flight: ${workerStats?.inFlightJobs ?? 'N/A'}`}
          icon={Timer}
          accent="amber"
        />
        <MetricCard
          title="Jobs Completed (Pod Lifetime)"
          value={workerStats?.completedJobs ?? null}
          subtitle={`Failed: ${workerStats?.failedJobs ?? 'N/A'} | Retried: ${workerStats?.retriedJobs ?? 'N/A'} | Dups skipped: ${workerStats?.duplicatesSkipped ?? 'N/A'}`}
          icon={CheckCircle2}
          accent="green"
        />
      </div>

      <WorkloadDemoPanel overview={overview} onRefreshNow={onRefreshNow} />

      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <h3 className="text-sm font-semibold text-white mb-3">Queue Depth History Chart</h3>
        <QueueHistoryChart data={history} />
      </div>
    </div>
  );
}
