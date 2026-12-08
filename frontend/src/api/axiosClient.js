// Central axios instance used by every API module.
// - Request interceptor attaches `Authorization: Bearer <accessToken>`.
// - Response interceptor transparently refreshes the access token on 401 via
//   POST /auth/refresh. Concurrent requests that fail while a refresh is in flight
//   are queued and replayed once the new token arrives. If the refresh fails the
//   session is cleared and the registered logout handler is invoked.
import axios from 'axios';
import { API_BASE_URL } from '../utils/constants';
import { tokenStorage } from '../utils/tokenStorage';

const axiosClient = axios.create({
  baseURL: API_BASE_URL,
  headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
  timeout: 60000,
});

// A bare client (no interceptors) used for the refresh call to avoid infinite loops.
export const refreshClient = axios.create({
  baseURL: API_BASE_URL,
  headers: { 'Content-Type': 'application/json' },
  timeout: 15000,
});

let isRefreshing = false;
let pendingQueue = [];
let onAuthFailure = () => {};
let onTokenRefreshed = () => {};

/** AuthContext registers callbacks so the interceptor can update React state. */
export function setAuthHandlers({ onFailure, onRefreshed } = {}) {
  onAuthFailure = onFailure || (() => {});
  onTokenRefreshed = onRefreshed || (() => {});
}

function flushQueue(error, token = null) {
  pendingQueue.forEach(({ resolve, reject }) => (error ? reject(error) : resolve(token)));
  pendingQueue = [];
}

const AUTH_ENDPOINTS = ['/auth/login', '/auth/register', '/auth/refresh', '/auth/logout'];
const isAuthEndpoint = (url = '') => AUTH_ENDPOINTS.some((p) => url.includes(p));

axiosClient.interceptors.request.use((config) => {
  const token = tokenStorage.getAccessToken();
  if (token && !config.headers?.Authorization) {
    config.headers = config.headers || {};
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

axiosClient.interceptors.response.use(
  (response) => response,
  async (error) => {
    const original = error.config;
    const status = error.response?.status;

    if (status !== 401 || !original || original._retry || isAuthEndpoint(original.url)) {
      return Promise.reject(error);
    }

    const refreshToken = tokenStorage.getRefreshToken();
    if (!refreshToken) {
      tokenStorage.clear();
      onAuthFailure();
      return Promise.reject(error);
    }

    // Another request is already refreshing: wait for it and replay.
    if (isRefreshing) {
      return new Promise((resolve, reject) => {
        pendingQueue.push({ resolve, reject });
      }).then((token) => {
        original._retry = true;
        original.headers.Authorization = `Bearer ${token}`;
        return axiosClient(original);
      });
    }

    original._retry = true;
    isRefreshing = true;
    try {
      const { data } = await refreshClient.post('/auth/refresh', { refreshToken });
      tokenStorage.setTokens(data);
      if (data.user) tokenStorage.setUser(data.user);
      onTokenRefreshed(data);
      flushQueue(null, data.accessToken);
      original.headers.Authorization = `Bearer ${data.accessToken}`;
      return axiosClient(original);
    } catch (refreshError) {
      flushQueue(refreshError);
      tokenStorage.clear();
      onAuthFailure();
      return Promise.reject(refreshError);
    } finally {
      isRefreshing = false;
    }
  },
);

export default axiosClient;
