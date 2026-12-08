// Health metric endpoints: list readings (filter by type/date range) and log a new reading.
import axiosClient from './axiosClient';

export const metricsApi = {
  /** @param {{type?:string, from?:string, to?:string}} params */
  list: (params = {}) => axiosClient.get('/health-metrics', { params }).then((r) => r.data),
  /** @param {{metricType:string, value:number, secondaryValue?:number, unit:string, recordedAt:string, notes?:string}} payload */
  create: (payload) => axiosClient.post('/health-metrics', payload).then((r) => r.data),
};

export default metricsApi;
