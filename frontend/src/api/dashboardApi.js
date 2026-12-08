// Dashboard summary endpoint: GET /dashboard/summary.
import axiosClient from './axiosClient';

export const dashboardApi = {
  getSummary: () => axiosClient.get('/dashboard/summary').then((r) => r.data),
};

export default dashboardApi;
