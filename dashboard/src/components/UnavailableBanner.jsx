import React from 'react';
import { AlertTriangle } from 'lucide-react';

export default function UnavailableBanner({ title = 'Telemetry Unavailable', message }) {
  return (
    <div className="rounded-xl bg-amber-950/35 border border-amber-500/40 px-4 py-3 flex items-start gap-3 text-sm text-amber-200">
      <AlertTriangle className="w-5 h-5 text-amber-400 shrink-0 mt-0.5" />
      <div>
        <div className="font-semibold text-amber-100">{title}</div>
        <div className="text-xs text-amber-200/80 mt-0.5">{message}</div>
      </div>
    </div>
  );
}
