import React from 'react';

const ACCENTS = {
  green: 'border-emerald-500/30',
  blue: 'border-sky-500/30',
  amber: 'border-amber-500/30',
  red: 'border-rose-500/30',
  default: 'border-slate-800',
};

export default function MetricCard({ title, value, subtitle, icon: Icon, accent = 'default', badge }) {
  const displayValue = value === null || value === undefined || value === '' ? 'UNAVAILABLE' : value;
  const isUnavailable = displayValue === 'UNAVAILABLE' || displayValue === 'MISSING';

  return (
    <div
      className={`rounded-xl bg-navy-900/90 border ${ACCENTS[accent] || ACCENTS.default} p-4 shadow-sm hover:border-slate-700 transition-colors`}
    >
      <div className="flex items-start justify-between gap-2">
        <span className="text-xs font-medium uppercase tracking-wider text-slate-400">{title}</span>
        {Icon && (
          <span className="p-1.5 rounded-lg bg-navy-850 text-slate-300 border border-slate-800">
            <Icon className="w-4 h-4" />
          </span>
        )}
      </div>
      <div className="mt-2 flex items-baseline justify-between gap-2">
        <span
          className={`text-2xl font-semibold tracking-tight ${
            isUnavailable ? 'text-amber-300 text-lg' : 'text-white'
          }`}
        >
          {displayValue}
        </span>
        {badge}
      </div>
      {subtitle && <p className="mt-1.5 text-xs text-slate-400 truncate">{subtitle}</p>}
    </div>
  );
}
