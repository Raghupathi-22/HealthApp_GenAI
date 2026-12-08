import { AxiosError } from 'axios';
import axiosClient, { refreshClient, setAuthHandlers } from '../api/axiosClient';
import { tokenStorage } from '../utils/tokenStorage';

// Custom axios adapters let us simulate server responses without network or extra libs.
const ok = (config, data = {}) => Promise.resolve({ data, status: 200, statusText: 'OK', headers: {}, config });
const unauthorized = (config) =>
  Promise.reject(
    new AxiosError('Unauthorized', 'ERR_BAD_REQUEST', config, null, {
      status: 401,
      statusText: 'Unauthorized',
      data: { title: 'Unauthorized', status: 401 },
      headers: {},
      config,
    }),
  );

describe('axiosClient interceptors', () => {
  let originalAdapter;
  let originalRefreshAdapter;

  beforeEach(() => {
    originalAdapter = axiosClient.defaults.adapter;
    originalRefreshAdapter = refreshClient.defaults.adapter;
    tokenStorage.setTokens({ accessToken: 'old-access', refreshToken: 'refresh-1' });
  });

  afterEach(() => {
    axiosClient.defaults.adapter = originalAdapter;
    refreshClient.defaults.adapter = originalRefreshAdapter;
    setAuthHandlers({});
  });

  it('attaches the Bearer access token', async () => {
    const adapter = vi.fn((config) => ok(config, { ok: true }));
    axiosClient.defaults.adapter = adapter;
    await axiosClient.get('/users/me');
    expect(adapter.mock.calls[0][0].headers.Authorization).toBe('Bearer old-access');
  });

  it('refreshes once on 401, queues concurrent requests and retries them with the new token', async () => {
    const seenTokens = [];
    axiosClient.defaults.adapter = vi.fn((config) => {
      const auth = config.headers.Authorization;
      seenTokens.push(auth);
      return auth === 'Bearer new-access' ? ok(config, { url: config.url }) : unauthorized(config);
    });
    const refreshAdapter = vi.fn(
      (config) =>
        new Promise((resolve) =>
          setTimeout(() => resolve({ data: { accessToken: 'new-access', refreshToken: 'refresh-2', user: { id: 'u1' } }, status: 200, statusText: 'OK', headers: {}, config }), 10),
        ),
    );
    refreshClient.defaults.adapter = refreshAdapter;
    const onRefreshed = vi.fn();
    setAuthHandlers({ onRefreshed });

    const [a, b] = await Promise.all([axiosClient.get('/reports'), axiosClient.get('/medications')]);

    expect(a.data.url).toBe('/reports');
    expect(b.data.url).toBe('/medications');
    expect(refreshAdapter).toHaveBeenCalledTimes(1);
    expect(JSON.parse(refreshAdapter.mock.calls[0][0].data)).toEqual({ refreshToken: 'refresh-1' });
    expect(refreshAdapter.mock.calls[0][0].url).toBe('/auth/refresh');
    expect(tokenStorage.getAccessToken()).toBe('new-access');
    expect(tokenStorage.getRefreshToken()).toBe('refresh-2');
    expect(onRefreshed).toHaveBeenCalledTimes(1);
    expect(seenTokens.filter((t) => t === 'Bearer new-access')).toHaveLength(2);
  });

  it('clears the session and calls the failure handler when refresh fails', async () => {
    axiosClient.defaults.adapter = vi.fn((config) => unauthorized(config));
    refreshClient.defaults.adapter = vi.fn((config) => unauthorized(config));
    const onFailure = vi.fn();
    setAuthHandlers({ onFailure });

    await expect(axiosClient.get('/dashboard/summary')).rejects.toBeTruthy();
    expect(onFailure).toHaveBeenCalledTimes(1);
    expect(tokenStorage.getAccessToken()).toBeNull();
    expect(tokenStorage.getRefreshToken()).toBeNull();
  });

  it('does not try to refresh for auth endpoints', async () => {
    axiosClient.defaults.adapter = vi.fn((config) => unauthorized(config));
    const refreshAdapter = vi.fn();
    refreshClient.defaults.adapter = refreshAdapter;

    await expect(axiosClient.post('/auth/login', { email: 'x', password: 'y' })).rejects.toMatchObject({
      response: { status: 401 },
    });
    expect(refreshAdapter).not.toHaveBeenCalled();
  });
});
