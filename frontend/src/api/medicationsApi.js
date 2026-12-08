// Medication endpoints: CRUD, intake logging and adherence statistics.
import axiosClient from './axiosClient';

export const medicationsApi = {
  list: (active) =>
    axiosClient
      .get('/medications', { params: active === undefined ? {} : { active } })
      .then((r) => r.data),
  create: (payload) => axiosClient.post('/medications', payload).then((r) => r.data),
  update: (id, payload) => axiosClient.put(`/medications/${id}`, payload).then((r) => r.data),
  remove: (id) => axiosClient.delete(`/medications/${id}`).then(() => undefined),

  /** @param {{scheduledAt:string, takenAt:string|null, status:'TAKEN'|'MISSED'|'SKIPPED'}} payload */
  logIntake: (id, payload) => axiosClient.post(`/medications/${id}/intakes`, payload).then((r) => r.data),
  listIntakes: (id, from, to) =>
    axiosClient.get(`/medications/${id}/intakes`, { params: { from, to } }).then((r) => r.data),
  getAdherence: (days = 30) =>
    axiosClient.get('/medications/adherence', { params: { days } }).then((r) => r.data),
};

export default medicationsApi;
