// Analytics endpoints: per-metric trends and the overall health overview.
import axiosClient from './axiosClient';

export const analyticsApi = {
  getTrends: (type, days = 30) =>
    axiosClient.get('/analytics/trends', { params: { type, days } }).then((r) => r.data),
  getOverview: () => axiosClient.get('/analytics/overview').then((r) => r.data),
};

export default analyticsApi;
