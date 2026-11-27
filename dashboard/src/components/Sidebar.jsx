import React from 'react';
import {
  Activity,
  BarChart3,
  Cpu,
  FlaskConical,
  Layers,
  LayoutDashboard,
  RefreshCcw,
  ShieldAlert,
} from 'lucide-react';

export const NAV_ITEMS = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard },
  { id: 'microservices', label: 'Microservices', icon: Cpu },
  { id: 'queue', label: 'Queue Monitoring', icon: Layers },
  { id: 'keda', label: 'KEDA Autoscaling', icon: Activity },
  { id: 'reliability', label: 'Metric Reliability', icon: ShieldAlert },
  { id: 'faults', label: 'Fault Injection Lab', icon: FlaskConical },
  { id: 'recovery', label: 'Recovery Monitoring', icon: RefreshCcw },
  { id: 'experiments', label: 'Experiment Results', icon: BarChart3 },
];

export default function Sidebar({ activePage, onSelect, mobileOpen, onClose }) {
  return (
    <>
      {mobileOpen && (
        <div
          className="fixed inset-0 bg-black/60 z-30 lg:hidden"
          onClick={onClose}
        />
      )}
      <aside
        className={`fixed lg:static inset-y-0 left-0 z-40 w-64 bg-navy-900 border-r border-slate-800/90 flex flex-col transition-transform duration-200 ${
          mobileOpen ? 'translate-x-0' : '-translate-x-full lg:translate-x-0'
        }`}
      >
        <div className="px-5 py-5 border-b border-slate-800/90">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-sky-500/20 border border-sky-400/30 flex items-center justify-center text-sky-300 font-bold text-sm">
              ED
            </div>
            <div>
              <h1 className="text-sm font-semibold text-white leading-tight">Event-Driven Workload</h1>
              <p className="text-[11px] text-slate-400">Cloud-Native Monitoring</p>
            </div>
          </div>
        </div>

        <nav className="flex-1 p-3 space-y-1 overflow-y-auto">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const active = activePage === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  onSelect(item.id);
                  onClose();
                }}
                className={`w-full flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors text-left ${
                  active
                    ? 'bg-sky-500/15 text-sky-300 border border-sky-500/30'
                    : 'text-slate-300 hover:bg-navy-850 hover:text-white border border-transparent'
                }`}
              >
                <Icon className="w-4 h-4 shrink-0" />
                <span>{item.label}</span>
              </button>
            );
          })}
        </nav>

        <div className="p-4 border-t border-slate-800/90 text-[11px] text-slate-500 space-y-1">
          <div>Namespace: event-driven-workload</div>
          <div>Autoscaler: KEDA 2.21.0 + HPA</div>
        </div>
      </aside>
    </>
  );
}
