// Appointment endpoints: list (optionally by status), book, cancel, reschedule.
import axiosClient from './axiosClient';

export const appointmentsApi = {
  list: (status) =>
    axiosClient.get('/appointments', { params: status ? { status } : {} }).then((r) => r.data),
  /** @param {{doctorId:string, startTime:string, reason:string, type:'IN_PERSON'|'VIDEO'}} payload */
  book: (payload) => axiosClient.post('/appointments', payload).then((r) => r.data),
  cancel: (id) => axiosClient.patch(`/appointments/${id}/cancel`).then((r) => r.data),
  reschedule: (id, startTime) =>
    axiosClient.patch(`/appointments/${id}/reschedule`, { startTime }).then((r) => r.data),
};

export default appointmentsApi;
