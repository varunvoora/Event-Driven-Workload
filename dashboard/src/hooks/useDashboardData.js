import { useCallback, useEffect, useState } from 'react';
import { fetchOverview, fetchReports } from '../services/api';

const MAX_HISTORY_POINTS = 60;

function fmtTime(isoString) {
  if (!isoString) return new Date().toLocaleTimeString([], { hour12: false });
  const d = new Date(isoString);
  return Number.isNaN(d.getTime()) ? String(isoString) : d.toLocaleTimeString([], { hour12: false });
}

export function useDashboardData(pollIntervalMs = 5000) {
  const [overview, setOverview] = useState(null);
  const [reports, setReports] = useState(null);
  const [history, setHistory] = useState([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState(null);
  const [reportsError, setReportsError] = useState(null);
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [lastUpdated, setLastUpdated] = useState(null);

  const loadReports = useCallback(async () => {
    try {
      const data = await fetchReports();
      setReports(data);
      setReportsError(null);
    } catch (err) {
      setReportsError(err?.response?.data?.message || err?.message || 'Failed loading reports');
    }
  }, []);

  const refreshNow = useCallback(async (isInitial = false) => {
    if (isInitial) {
      setLoading(true);
    } else {
      setRefreshing(true);
    }
    try {
      const data = await fetchOverview();
      setOverview(data);
      setError(null);
      setLastUpdated(data?.timestamp || new Date().toISOString());

      const k8sAvail = Boolean(data?.kubernetes?.available);
      const adpStatus = data?.reliabilityAdapter?.status;
      const point = {
        time: fmtTime(data?.timestamp),
        rawTimestamp: data?.timestamp,
        redisQueueDepth:
          typeof data?.producerStats?.currentQueueDepth === 'number'
            ? data.producerStats.currentQueueDepth
            : null,
        metricSourceDepth:
          data?.metricSource?.stats?.reachable &&
          data?.metricSource?.stats?.httpStatus === 200 &&
          typeof data?.metricSource?.stats?.data?.queueDepth === 'number'
            ? data.metricSource.stats.data.queueDepth
            : null,
        adapterEffectiveDepth:
          typeof adpStatus?.effectiveQueueDepth === 'number' ? adpStatus.effectiveQueueDepth : null,
        workerSpecReplicas: k8sAvail ? data?.kubernetes?.workerDeployment?.specReplicas ?? null : null,
        workerReadyReplicas: k8sAvail ? data?.kubernetes?.workerDeployment?.readyReplicas ?? null : null,
        hpaDesiredReplicas: k8sAvail ? data?.kubernetes?.hpa?.desiredReplicas ?? null : null,
        fallbackActive: k8sAvail ? (data?.kubernetes?.scaledObject?.fallbackActive ? 1 : 0) : null,
      };
      setHistory((prev) => [...prev.slice(-(MAX_HISTORY_POINTS - 1)), point]);
    } catch (err) {
      setError(err?.response?.data?.message || err?.message || 'Backend connection unavailable');
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, []);

  useEffect(() => {
    refreshNow(true);
    loadReports();
  }, [refreshNow, loadReports]);

  useEffect(() => {
    if (!autoRefresh) return undefined;
    const id = setInterval(() => {
      refreshNow(false);
    }, pollIntervalMs);
    return () => clearInterval(id);
  }, [autoRefresh, pollIntervalMs, refreshNow]);

  return {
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
    refreshNow: () => refreshNow(false),
    reloadReports: loadReports,
  };
}
