import React from 'react';

const STYLES = {
  green: 'bg-emerald-500/15 text-emerald-300 border-emerald-500/30',
  blue: 'bg-sky-500/15 text-sky-300 border-sky-500/30',
  amber: 'bg-amber-500/15 text-amber-300 border-amber-500/30',
  red: 'bg-rose-500/15 text-rose-300 border-rose-500/30',
  slate: 'bg-slate-700/40 text-slate-300 border-slate-600/50',
};

export function resolveTone(status) {
  const s = String(status || '').toUpperCase();
  if (['UP', 'HEALTHY', 'NORMAL', 'PASS', 'TRUE', 'ACTIVE', 'READY', 'HAPPY'].includes(s)) return 'green';
  if (['RECOVERING', 'KUBECTL_PROXY', 'IN_CLUSTER_RBAC'].includes(s)) return 'blue';
  if (['DEGRADED', 'DEGRADED_STALE', 'INSUFFICIENT_EVIDENCE', 'FALLBACK', 'WARNING'].includes(s)) return 'amber';
  if (['FAIL', 'DOWN', 'UNAVAILABLE', 'SAFE_DEGRADED', 'ERROR', 'FALSE'].includes(s)) return 'red';
  return 'slate';
}

export default function StatusBadge({ label, tone, dot = true }) {
  const resolved = tone || resolveTone(label);
  const dotColor = {
    green: 'bg-emerald-400',
    blue: 'bg-sky-400',
    amber: 'bg-amber-400',
    red: 'bg-rose-400',
    slate: 'bg-slate-400',
  }[resolved];

  return (
    <span
      className={`inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-xs font-medium border ${STYLES[resolved] || STYLES.slate}`}
    >
      {dot && <span className={`w-1.5 h-1.5 rounded-full ${dotColor}`} />}
      {label ?? 'UNAVAILABLE'}
    </span>
  );
}
