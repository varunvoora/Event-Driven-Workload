import React, { useEffect, useState } from 'react';
import DashboardLayout from './layouts/DashboardLayout';
import { useDashboardData } from './hooks/useDashboardData';
import OverviewPage from './pages/OverviewPage';
import MicroservicesPage from './pages/MicroservicesPage';
import QueueMonitoringPage from './pages/QueueMonitoringPage';
import KedaAutoscalingPage from './pages/KedaAutoscalingPage';
import MetricReliabilityPage from './pages/MetricReliabilityPage';
import FaultInjectionLabPage from './pages/FaultInjectionLabPage';
import RecoveryMonitoringPage from './pages/RecoveryMonitoringPage';
import ExperimentResultsPage from './pages/ExperimentResultsPage';

const VALID_PAGES = new Set([
  'overview',
  'microservices',
  'queue',
  'keda',
  'reliability',
  'faults',
  'recovery',
  'experiments',
]);

function readInitialPage() {
  const hash = window.location.hash.replace(/^#\/?/, '').toLowerCase();
  return VALID_PAGES.has(hash) ? hash : 'overview';
}

export default function App() {
  const [activePage, setActivePage] = useState(readInitialPage);

  useEffect(() => {
    const onHashChange = () => setActivePage(readInitialPage());
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);

  function handleSelectPage(pageId) {
    setActivePage(pageId);
    if (window.location.hash !== `#${pageId}`) {
      window.location.hash = `#${pageId}`;
    }
  }
  const {
    overview,
    reports,
    reportsError,
    history,
    loading,
    refreshing,
    error,
    autoRefresh,
    setAutoRefresh,
    lastUpdated,
    refreshNow,
  } = useDashboardData(5000);

  function renderPage() {
    switch (activePage) {
      case 'overview':
        return <OverviewPage overview={overview} history={history} loading={loading} onRefreshNow={refreshNow} />;
      case 'microservices':
        return <MicroservicesPage overview={overview} />;
      case 'queue':
        return <QueueMonitoringPage overview={overview} history={history} onRefreshNow={refreshNow} />;
      case 'keda':
        return <KedaAutoscalingPage overview={overview} history={history} />;
      case 'reliability':
        return <MetricReliabilityPage overview={overview} />;
      case 'faults':
        return <FaultInjectionLabPage overview={overview} onRefreshNow={refreshNow} />;
      case 'recovery':
        return <RecoveryMonitoringPage overview={overview} history={history} onRefreshNow={refreshNow} />;
      case 'experiments':
        return <ExperimentResultsPage reports={reports} reportsError={reportsError} />;
      default:
        return <OverviewPage overview={overview} history={history} loading={loading} onRefreshNow={refreshNow} />;
    }
  }

  return (
    <DashboardLayout
      activePage={activePage}
      onSelectPage={handleSelectPage}
      lastUpdated={lastUpdated}
      refreshing={refreshing}
      error={error}
      autoRefresh={autoRefresh}
      onToggleAutoRefresh={() => setAutoRefresh((v) => !v)}
      onRefreshNow={refreshNow}
    >
      {renderPage()}
    </DashboardLayout>
  );
}
