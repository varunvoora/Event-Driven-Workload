import React from 'react';
import StatusBadge from './StatusBadge';

export default function ServiceCard({ service }) {
  if (!service) return null;
  const { name, reachable, status, httpStatus, latencyMs, checkedAt, error } = service;

  return (
    <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4 flex flex-col justify-between gap-3">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h3 className="text-sm font-semibold text-white">{name}</h3>
          <p className="text-xs text-slate-400 mt-0.5">
            HTTP: {httpStatus ? `${httpStatus}` : 'N/A'} {typeof latencyMs === 'number' ? `(${latencyMs} ms)` : ''}
          </p>
        </div>
        <StatusBadge label={reachable ? status : 'UNAVAILABLE'} />
      </div>

      {error && (
        <div className="text-xs text-rose-300 bg-rose-950/40 border border-rose-500/30 rounded-lg px-2.5 py-1.5 break-all">
          {error}
        </div>
      )}

      <div className="text-[11px] text-slate-500 border-t border-slate-800/80 pt-2">
        Last check: {checkedAt ? new Date(checkedAt).toLocaleTimeString([], { hour12: false }) : 'Never'}
      </div>
    </div>
  );
}
