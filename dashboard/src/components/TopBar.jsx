import React from 'react';
import { Menu, RefreshCw, Wifi, WifiOff } from 'lucide-react';
import StatusBadge from './StatusBadge';

export default function TopBar({
  title,
  lastUpdated,
  refreshing,
  error,
  autoRefresh,
  onToggleAutoRefresh,
  onRefreshNow,
  onOpenMenu,
}) {
  return (
    <header className="sticky top-0 z-20 bg-navy-900/95 backdrop-blur border-b border-slate-800/90 px-4 lg:px-6 py-3 flex flex-wrap items-center justify-between gap-3">
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={onOpenMenu}
          className="lg:hidden p-2 rounded-lg bg-navy-850 border border-slate-800 text-slate-300"
          aria-label="Open navigation"
        >
          <Menu className="w-4 h-4" />
        </button>
        <div>
          <h2 className="text-base font-semibold text-white">{title}</h2>
          <p className="text-xs text-slate-400">Event-Driven Workload Monitoring</p>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-3">
        <div className="flex items-center gap-1.5 text-xs">
          {error ? (
            <>
              <WifiOff className="w-3.5 h-3.5 text-rose-400" />
              <StatusBadge label="DISCONNECTED" tone="red" dot={false} />
            </>
          ) : (
            <>
              <Wifi className="w-3.5 h-3.5 text-emerald-400" />
              <StatusBadge label="CONNECTED" tone="green" dot={false} />
            </>
          )}
        </div>

        <span className="text-xs text-slate-400 hidden sm:inline">
          Updated: {lastUpdated ? new Date(lastUpdated).toLocaleTimeString([], { hour12: false }) : 'Pending'}
        </span>

        <button
          type="button"
          onClick={onToggleAutoRefresh}
          className={`px-2.5 py-1.5 rounded-lg text-xs font-medium border transition-colors ${
            autoRefresh
              ? 'bg-emerald-500/10 text-emerald-300 border-emerald-500/30'
              : 'bg-navy-850 text-slate-400 border-slate-700'
          }`}
        >
          Auto 5s: {autoRefresh ? 'ON' : 'OFF'}
        </button>

        <button
          type="button"
          onClick={onRefreshNow}
          disabled={refreshing}
          className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-sky-600 hover:bg-sky-500 disabled:opacity-60 text-xs font-medium text-white transition-colors"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${refreshing ? 'animate-spin' : ''}`} />
          Refresh
        </button>
      </div>
    </header>
  );
}
