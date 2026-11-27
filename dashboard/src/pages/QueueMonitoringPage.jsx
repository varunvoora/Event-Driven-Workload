import React, { useState } from 'react';
import { CheckCircle2, Layers, Send, Timer } from 'lucide-react';
import MetricCard from '../components/MetricCard';
import StatusBadge from '../components/StatusBadge';
import QueueHistoryChart from '../charts/QueueHistoryChart';
import { submitWorkloadBatch } from '../services/api';

export default function QueueMonitoringPage({ overview, history, onRefreshNow }) {
  const [count, setCount] = useState(30);
  const [sleepMs, setSleepMs] = useState(2500);
  const [submitting, setSubmitting] = useState(false);
  const [submitResult, setSubmitResult] = useState(null);

  const producerStats = overview?.producerStats;
  const workerStats = overview?.workerStats;

  async function handleSubmit(e) {
    e.preventDefault();
    setSubmitting(true);
    setSubmitResult(null);
    try {
      const res = await submitWorkloadBatch({ count: Number(count), jobType: 'dashboard-load', sleepMs: Number(sleepMs) });
      setSubmitResult(res);
      await onRefreshNow();
    } catch (err) {
      setSubmitResult({ ok: false, error: err?.message || 'Failed submitting batch' });
    } finally {
      setSubmitting(false);
    }
  }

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

      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
          <h3 className="text-sm font-semibold text-white">Submit Real Workload Batch (`POST /api/jobs/batch`)</h3>
          <span className="text-xs text-slate-400">Triggers real Redis RPUSH + worker BLPOP + KEDA scaling</span>
        </div>
        <form onSubmit={handleSubmit} className="flex flex-wrap items-end gap-4">
          <div>
            <label className="block text-xs text-slate-400 mb-1">Job Count (1–200)</label>
            <input
              type="number"
              min="1"
              max="200"
              value={count}
              onChange={(e) => setCount(e.target.value)}
              className="w-32 rounded-lg bg-navy-950 border border-slate-700 px-3 py-1.5 text-sm text-white"
            />
          </div>
          <div>
            <label className="block text-xs text-slate-400 mb-1">Payload Delay (sleepMs)</label>
            <input
              type="number"
              min="0"
              max="4500"
              value={sleepMs}
              onChange={(e) => setSleepMs(e.target.value)}
              className="w-36 rounded-lg bg-navy-950 border border-slate-700 px-3 py-1.5 text-sm text-white"
            />
          </div>
          <button
            type="submit"
            disabled={submitting}
            className="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-sky-600 hover:bg-sky-500 disabled:opacity-60 text-sm font-medium text-white"
          >
            <Send className="w-4 h-4" />
            {submitting ? 'Submitting...' : 'Submit Batch'}
          </button>
        </form>

        {submitResult && (
          <pre className="mt-3 rounded-lg bg-navy-950 border border-slate-800 p-3 text-xs text-slate-300 overflow-x-auto max-h-40">
            {JSON.stringify(submitResult, null, 2)}
          </pre>
        )}
      </div>

      <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
        <h3 className="text-sm font-semibold text-white mb-3">Queue Depth History Chart</h3>
        <QueueHistoryChart data={history} />
      </div>
    </div>
  );
}
