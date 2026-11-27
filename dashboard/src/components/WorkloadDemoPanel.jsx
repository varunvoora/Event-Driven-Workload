import React, { useState } from 'react';
import {
  Activity,
  AlertCircle,
  CheckCircle2,
  Cpu,
  Flame,
  Gauge,
  Layers,
  Loader2,
  Send,
  Zap,
} from 'lucide-react';
import StatusBadge from './StatusBadge';
import { submitWorkloadBatch } from '../services/api';

export const WORKLOAD_SIZES = [10, 25, 50, 100];

export const WORKLOAD_SCENARIOS = [
  {
    id: 'normal',
    label: 'Normal Load',
    jobType: 'demo-normal-load',
    defaultCount: 10,
    sleepMs: 1500,
    description: 'Steady baseline jobs to verify single-worker processing',
    icon: Gauge,
    accentClass: 'border-emerald-500/40 bg-emerald-500/10 text-emerald-200',
  },
  {
    id: 'high',
    label: 'High Load',
    jobType: 'demo-high-load',
    defaultCount: 50,
    sleepMs: 2500,
    description: 'Sustained backlog to demonstrate KEDA scale-up',
    icon: Flame,
    accentClass: 'border-amber-500/40 bg-amber-500/10 text-amber-200',
  },
  {
    id: 'burst',
    label: 'Burst Load',
    jobType: 'demo-burst-load',
    defaultCount: 100,
    sleepMs: 3000,
    description: 'Sharp spike batch for rapid queue saturation & scaling',
    icon: Zap,
    accentClass: 'border-sky-500/40 bg-sky-500/10 text-sky-200',
  },
];

function resolveKedaStatusLabel(k8s) {
  if (!k8s?.available) return 'UNAVAILABLE';
  if (k8s?.scaledObject?.fallbackActive) return 'FALLBACK ACTIVE';
  if (k8s?.scaledObject?.active) return 'ACTIVE';
  if (k8s?.scaledObject?.ready) return 'READY';
  return 'NOT READY';
}

function extractSubmissionError(res, fallbackMessage) {
  if (res?.error) return String(res.error);
  const body = res?.body;
  if (typeof body === 'string' && body.trim()) return body;
  if (body && typeof body === 'object') {
    if (body.message) return String(body.message);
    if (body.error) return String(body.error);
  }
  if (res?.httpStatus !== undefined) {
    return `Submission rejected with upstream HTTP ${res.httpStatus}`;
  }
  return fallbackMessage || 'Failed to submit workload batch';
}

export default function WorkloadDemoPanel({ overview, onRefreshNow }) {
  const [scenarioId, setScenarioId] = useState('normal');
  const [selectedCount, setSelectedCount] = useState(10);
  const [submitting, setSubmitting] = useState(false);
  const [submitState, setSubmitState] = useState(null);

  const activeScenario =
    WORKLOAD_SCENARIOS.find((scenario) => scenario.id === scenarioId) || WORKLOAD_SCENARIOS[0];

  const producerStats = overview?.producerStats;
  const workerStats = overview?.workerStats;
  const adpStatus = overview?.reliabilityAdapter?.status;
  const k8s = overview?.kubernetes;
  const k8sAvail = Boolean(k8s?.available);

  const kedaStatusLabel = resolveKedaStatusLabel(k8s);
  const workerReplicaDisplay = k8sAvail
    ? `${k8s?.workerDeployment?.readyReplicas ?? 0} / ${k8s?.workerDeployment?.specReplicas ?? '?'}`
    : adpStatus?.observedReplicas ?? 'UNAVAILABLE';

  function handleSelectScenario(scenario) {
    setScenarioId(scenario.id);
    setSelectedCount(scenario.defaultCount);
  }

  async function handleSubmitWorkload() {
    setSubmitting(true);
    setSubmitState(null);

    try {
      const res = await submitWorkloadBatch({
        count: selectedCount,
        jobType: activeScenario.jobType,
        sleepMs: activeScenario.sleepMs,
      });

      if (res?.ok === true) {
        setSubmitState({
          type: 'success',
          scenarioLabel: activeScenario.label,
          jobType: activeScenario.jobType,
          sleepMs: activeScenario.sleepMs,
          requestedCount: selectedCount,
          httpStatus: res.httpStatus,
          latencyMs: res.latencyMs,
          body: res.body || {},
        });
        if (typeof onRefreshNow === 'function') {
          await onRefreshNow();
        }
      } else {
        setSubmitState({
          type: 'error',
          message: extractSubmissionError(res, 'Workload submission did not succeed'),
          httpStatus: res?.httpStatus ?? null,
        });
      }
    } catch (err) {
      const errMsg =
        err?.response?.data?.message ||
        err?.response?.data?.error ||
        err?.message ||
        'Network error while submitting workload batch';
      setSubmitState({
        type: 'error',
        message: errMsg,
        httpStatus: err?.response?.status ?? null,
      });
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section
      aria-label="Workload Demo"
      className="rounded-xl bg-navy-900/90 border border-slate-800 p-5 shadow-sm space-y-4"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <h3 className="text-base font-semibold text-white">Workload Demo</h3>
            <StatusBadge label="Natural Drain" tone="blue" dot={false} />
          </div>
          <p className="text-xs text-slate-400 mt-1">
            Dispatch real batch jobs through{' '}
            <code className="text-slate-300">POST /api/dashboard/workload/submit</code> into Redis{' '}
            <code className="text-slate-300">jobs</code>. Faults F1–F5 stay manually controlled.
          </p>
        </div>

        <button
          type="button"
          onClick={handleSubmitWorkload}
          disabled={submitting}
          className="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-sky-600 hover:bg-sky-500 disabled:opacity-60 disabled:cursor-not-allowed text-sm font-medium text-white transition-colors"
        >
          {submitting ? <Loader2 className="w-4 h-4 animate-spin" /> : <Send className="w-4 h-4" />}
          {submitting
            ? `Submitting ${selectedCount} jobs...`
            : `Run ${activeScenario.label} (${selectedCount} jobs)`}
        </button>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
        <div className="lg:col-span-7 space-y-2">
          <span className="block text-xs font-medium uppercase tracking-wider text-slate-400">
            1. Workload Scenario
          </span>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
            {WORKLOAD_SCENARIOS.map((scenario) => {
              const Icon = scenario.icon;
              const selected = scenario.id === activeScenario.id;
              return (
                <button
                  key={scenario.id}
                  type="button"
                  onClick={() => handleSelectScenario(scenario)}
                  disabled={submitting}
                  className={`text-left rounded-lg border p-3 transition-colors disabled:opacity-60 ${
                    selected
                      ? scenario.accentClass
                      : 'border-slate-800 bg-navy-950/70 text-slate-300 hover:border-slate-700'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-sm font-semibold text-white">{scenario.label}</span>
                    <Icon className="w-4 h-4 shrink-0" />
                  </div>
                  <p className="text-[11px] text-slate-400 mt-1 leading-snug">{scenario.description}</p>
                  <div className="mt-2 flex flex-wrap gap-1.5 text-[11px] font-mono text-slate-300">
                    <span>{scenario.defaultCount} default</span>
                    <span>•</span>
                    <span>{scenario.sleepMs}ms</span>
                  </div>
                </button>
              );
            })}
          </div>
        </div>

        <div className="lg:col-span-5 space-y-2">
          <span className="block text-xs font-medium uppercase tracking-wider text-slate-400">
            2. Workload Size (Jobs)
          </span>
          <div className="grid grid-cols-4 gap-2">
            {WORKLOAD_SIZES.map((size) => {
              const selected = selectedCount === size;
              return (
                <button
                  key={size}
                  type="button"
                  onClick={() => setSelectedCount(size)}
                  disabled={submitting}
                  className={`rounded-lg border py-2.5 px-3 text-sm font-semibold transition-colors disabled:opacity-60 ${
                    selected
                      ? 'border-sky-400 bg-sky-500/20 text-white'
                      : 'border-slate-800 bg-navy-950/70 text-slate-300 hover:border-slate-700 hover:text-white'
                  }`}
                >
                  {size}
                </button>
              );
            })}
          </div>
          <div className="rounded-lg bg-navy-950/70 border border-slate-800/90 px-3 py-2 text-xs text-slate-400 flex flex-wrap items-center justify-between gap-2">
            <span>
              jobType: <code className="text-slate-200">{activeScenario.jobType}</code>
            </span>
            <span>
              sleepMs: <code className="text-slate-200">{activeScenario.sleepMs}</code>
            </span>
            <span>
              count: <code className="text-slate-200">{selectedCount}</code>
            </span>
          </div>
        </div>
      </div>

      {submitting && (
        <div className="rounded-lg bg-sky-500/10 border border-sky-500/30 px-3.5 py-2.5 flex items-center gap-2.5 text-xs text-sky-200">
          <Loader2 className="w-4 h-4 animate-spin shrink-0" />
          <span>
            Enqueuing {selectedCount} jobs ({activeScenario.jobType}, sleepMs={activeScenario.sleepMs}) to Redis queue...
          </span>
        </div>
      )}

      {submitState?.type === 'success' && (
        <div className="rounded-lg bg-emerald-500/10 border border-emerald-500/30 p-3.5 space-y-1.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-sm font-medium text-emerald-300">
              <CheckCircle2 className="w-4 h-4 shrink-0" />
              <span>
                Submitted {submitState.body.jobsCreated ?? submitState.requestedCount} jobs via{' '}
                {submitState.scenarioLabel}
              </span>
            </div>
            <span className="text-xs font-mono text-emerald-200">
              HTTP {submitState.httpStatus} • {submitState.latencyMs}ms
            </span>
          </div>
          <div className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-slate-300">
            <span>
              Queue Key: <code className="text-white">{submitState.body.queueKey ?? 'jobs'}</code>
            </span>
            <span>
              Queue Depth After Push:{' '}
              <strong className="text-white">{submitState.body.queueDepth ?? 'N/A'}</strong>
            </span>
            <span>
              Job Type: <code className="text-white">{submitState.jobType}</code>
            </span>
            {submitState.body.submittedAt && (
              <span>
                Submitted At:{' '}
                <code className="text-slate-200">{String(submitState.body.submittedAt)}</code>
              </span>
            )}
          </div>
        </div>
      )}

      {submitState?.type === 'error' && (
        <div className="rounded-lg bg-rose-500/10 border border-rose-500/30 p-3.5 flex items-start gap-2.5 text-xs text-rose-200">
          <AlertCircle className="w-4 h-4 text-rose-400 shrink-0 mt-0.5" />
          <div>
            <p className="font-medium text-rose-300">
              Workload submission failed
              {submitState.httpStatus !== null ? ` (HTTP ${submitState.httpStatus})` : ''}
            </p>
            <p className="mt-0.5 text-rose-200/90">{submitState.message}</p>
          </div>
        </div>
      )}

      <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-5 gap-3 pt-1">
        <div className="rounded-lg bg-navy-950/80 border border-slate-800 px-3 py-2.5">
          <div className="flex items-center justify-between text-[11px] uppercase tracking-wider text-slate-400">
            <span>Queue Depth</span>
            <Layers className="w-3.5 h-3.5 text-sky-400" />
          </div>
          <p className="mt-1 text-lg font-semibold text-white">
            {producerStats?.currentQueueDepth ?? 'UNAVAILABLE'}
          </p>
          <p className="text-[11px] text-slate-400 truncate">
            Pending: {workerStats?.pendingJobs ?? 'N/A'}
          </p>
        </div>

        <div className="rounded-lg bg-navy-950/80 border border-slate-800 px-3 py-2.5">
          <div className="flex items-center justify-between text-[11px] uppercase tracking-wider text-slate-400">
            <span>Completed Jobs</span>
            <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
          </div>
          <p className="mt-1 text-lg font-semibold text-white">
            {workerStats?.completedJobs ?? 'UNAVAILABLE'}
          </p>
          <p className="text-[11px] text-slate-400 truncate">
            Retried: {workerStats?.retriedJobs ?? 'N/A'}
          </p>
        </div>

        <div className="rounded-lg bg-navy-950/80 border border-slate-800 px-3 py-2.5">
          <div className="flex items-center justify-between text-[11px] uppercase tracking-wider text-slate-400">
            <span>Failed Jobs</span>
            <AlertCircle className="w-3.5 h-3.5 text-rose-400" />
          </div>
          <p className="mt-1 text-lg font-semibold text-white">
            {workerStats?.failedJobs ?? 'UNAVAILABLE'}
          </p>
          <p className="text-[11px] text-slate-400 truncate">
            Dups skipped: {workerStats?.duplicatesSkipped ?? 'N/A'}
          </p>
        </div>

        <div className="rounded-lg bg-navy-950/80 border border-slate-800 px-3 py-2.5">
          <div className="flex items-center justify-between text-[11px] uppercase tracking-wider text-slate-400">
            <span>Worker Replicas</span>
            <Cpu className="w-3.5 h-3.5 text-amber-400" />
          </div>
          <p className="mt-1 text-lg font-semibold text-white">{workerReplicaDisplay}</p>
          <p className="text-[11px] text-slate-400 truncate">
            HPA Desired: {k8sAvail ? k8s?.hpa?.desiredReplicas ?? 'N/A' : 'Unavailable'}
          </p>
        </div>

        <div className="col-span-2 sm:col-span-1 rounded-lg bg-navy-950/80 border border-slate-800 px-3 py-2.5">
          <div className="flex items-center justify-between text-[11px] uppercase tracking-wider text-slate-400">
            <span>KEDA Scaling</span>
            <Activity className="w-3.5 h-3.5 text-sky-400" />
          </div>
          <div className="mt-1.5">
            <StatusBadge label={kedaStatusLabel} />
          </div>
          <p className="mt-1 text-[11px] text-slate-400 truncate">
            Adapter: {adpStatus?.mode ?? 'N/A'}
          </p>
        </div>
      </div>
    </section>
  );
}
