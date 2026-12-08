// Doctor directory endpoints: search by specialty and fetch bookable slots for a date.
import axiosClient from './axiosClient';

export const doctorsApi = {
  list: (specialty) =>
    axiosClient.get('/doctors', { params: specialty ? { specialty } : {} }).then((r) => r.data),
  /** @param {string} id doctor id  @param {string} date yyyy-MM-dd */
  getSlots: (id, date) => axiosClient.get(`/doctors/${id}/slots`, { params: { date } }).then((r) => r.data),
};

export default doctorsApi;
