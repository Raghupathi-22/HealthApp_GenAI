// Auth & user profile endpoints: /auth/* and /users/me.
import axiosClient from './axiosClient';

export const authApi = {
  login: (credentials) => axiosClient.post('/auth/login', credentials).then((r) => r.data),
  register: (payload) => axiosClient.post('/auth/register', payload).then((r) => r.data),
  refresh: (refreshToken) => axiosClient.post('/auth/refresh', { refreshToken }).then((r) => r.data),
  logout: (refreshToken) => axiosClient.post('/auth/logout', { refreshToken }).then(() => undefined),
  getMe: () => axiosClient.get('/users/me').then((r) => r.data),
  updateMe: (payload) => axiosClient.put('/users/me', payload).then((r) => r.data),
};

export default authApi;
