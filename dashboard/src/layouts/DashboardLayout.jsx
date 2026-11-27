import React, { useState } from 'react';
import Sidebar, { NAV_ITEMS } from '../components/Sidebar';
import TopBar from '../components/TopBar';
import UnavailableBanner from '../components/UnavailableBanner';

export default function DashboardLayout({
  activePage,
  onSelectPage,
  lastUpdated,
  refreshing,
  error,
  autoRefresh,
  onToggleAutoRefresh,
  onRefreshNow,
  children,
}) {
  const [mobileOpen, setMobileOpen] = useState(false);
  const currentNav = NAV_ITEMS.find((i) => i.id === activePage) || NAV_ITEMS[0];

  return (
    <div className="min-h-screen flex bg-navy-950 text-slate-100">
      <Sidebar
        activePage={activePage}
        onSelect={onSelectPage}
        mobileOpen={mobileOpen}
        onClose={() => setMobileOpen(false)}
      />
      <div className="flex-1 flex flex-col min-w-0">
        <TopBar
          title={currentNav.label}
          lastUpdated={lastUpdated}
          refreshing={refreshing}
          error={error}
          autoRefresh={autoRefresh}
          onToggleAutoRefresh={onToggleAutoRefresh}
          onRefreshNow={onRefreshNow}
          onOpenMenu={() => setMobileOpen(true)}
        />
        <main className="flex-1 p-4 lg:p-6 space-y-5 overflow-y-auto">
          {error && (
            <UnavailableBanner
              title="Dashboard Backend Unreachable"
              message={`${error}. Showing last received telemetry only; unavailable metrics are never substituted with zero.`}
            />
          )}
          {children}
        </main>
      </div>
    </div>
  );
}
