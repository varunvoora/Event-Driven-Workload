import React from 'react';
import ServiceCard from '../components/ServiceCard';
import StatusBadge from '../components/StatusBadge';
import UnavailableBanner from '../components/UnavailableBanner';

export default function MicroservicesPage({ overview }) {
  const services = overview?.services ? Object.values(overview.services) : [];
  const k8s = overview?.kubernetes;
  const pods = k8s?.available && Array.isArray(k8s.pods) ? k8s.pods : [];

  return (
    <div className="space-y-5">
      <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
        {services.map((svc) => (
          <div key={svc.name} className="space-y-2">
            <ServiceCard service={svc} />
            {(svc.stats || svc.details) && (
              <pre className="rounded-xl bg-navy-950 border border-slate-800/80 p-3 text-[11px] text-slate-300 overflow-x-auto max-h-40">
                {JSON.stringify(svc.stats || svc.details, null, 2)}
              </pre>
            )}
          </div>
        ))}
      </div>

      {!k8s?.available && (
        <UnavailableBanner
          title="Cluster Pod List Unavailable"
          message={k8s?.message || 'Kubernetes pod listing unavailable outside cluster RBAC.'}
        />
      )}

      {k8s?.available && (
        <div className="rounded-xl bg-navy-900/90 border border-slate-800 p-4">
          <h3 className="text-sm font-semibold text-white mb-3">Kubernetes Pods (event-driven-workload)</h3>
          <div className="overflow-x-auto">
            <table className="w-full text-xs text-left">
              <thead className="text-slate-400 border-b border-slate-800">
                <tr>
                  <th className="py-2 pr-4">Pod Name</th>
                  <th className="py-2 pr-4">App Label</th>
                  <th className="py-2 pr-4">Phase</th>
                  <th className="py-2 pr-4">Ready</th>
                  <th className="py-2 pr-4">Restarts</th>
                  <th className="py-2">Pod IP</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/70">
                {pods.map((p) => (
                  <tr key={p.name}>
                    <td className="py-2.5 pr-4 font-mono text-slate-200">{p.name}</td>
                    <td className="py-2.5 pr-4 text-slate-300">{p.app || 'N/A'}</td>
                    <td className="py-2.5 pr-4">
                      <StatusBadge label={p.phase} />
                    </td>
                    <td className="py-2.5 pr-4">
                      <StatusBadge label={p.ready ? 'READY' : 'NOT READY'} tone={p.ready ? 'green' : 'red'} />
                    </td>
                    <td className="py-2.5 pr-4 text-slate-300">{p.restarts}</td>
                    <td className="py-2.5 font-mono text-slate-400">{p.podIP || 'N/A'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </div>
  );
}
