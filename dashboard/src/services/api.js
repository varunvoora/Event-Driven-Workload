import axios from 'axios';

const baseURL = import.meta.env.VITE_API_BASE_URL || '/api/dashboard';

export const dashboardApi = axios.create({
  baseURL,
  timeout: 6000,
});

export async function fetchOverview() {
  const { data } = await dashboardApi.get('/overview');
  return data;
}

export async function fetchReports() {
  const { data } = await dashboardApi.get('/reports');
  return data;
}

export async function fetchFaultStatus() {
  const { data } = await dashboardApi.get('/faults/status');
  return data;
}

export async function triggerFault(fault, action) {
  const { data } = await dashboardApi.post(`/faults/${fault}/${action}`);
  return data;
}

export async function resetAllFaults() {
  const { data } = await dashboardApi.post('/faults/reset');
  return data;
}

export async function submitWorkloadBatch(payload) {
  const { data } = await dashboardApi.post('/workload/submit', payload);
  return data;
}
