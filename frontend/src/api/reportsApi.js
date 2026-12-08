// Medical report endpoints: multipart upload, list, delete and AI analysis.
import axiosClient from './axiosClient';

export const reportsApi = {
  list: () => axiosClient.get('/reports').then((r) => r.data),
  get: (id) => axiosClient.get(`/reports/${id}`).then((r) => r.data),
  remove: (id) => axiosClient.delete(`/reports/${id}`).then(() => undefined),

  /**
   * Uploads a report as multipart/form-data.
   * @param {{file: File, title: string, reportType: string, reportDate?: string}} payload
   * @param {(percent:number)=>void} [onProgress] upload progress callback (0-100)
   */
  upload: ({ file, title, reportType, reportDate }, onProgress) => {
    const form = new FormData();
    form.append('file', file);
    form.append('title', title);
    form.append('reportType', reportType);
    if (reportDate) form.append('reportDate', reportDate);
    return axiosClient
      .post('/reports', form, {
        headers: { 'Content-Type': 'multipart/form-data' },
        timeout: 120000,
        onUploadProgress: (evt) => {
          if (onProgress && evt.total) onProgress(Math.round((evt.loaded * 100) / evt.total));
        },
      })
      .then((r) => r.data);
  },

  analyze: (id) => axiosClient.post(`/reports/${id}/analyze`, null, { timeout: 120000 }).then((r) => r.data),
  getAnalysis: (id) => axiosClient.get(`/reports/${id}/analysis`).then((r) => r.data),
};

export default reportsApi;
