/* eslint-disable react-refresh/only-export-components -- context modules export provider + hook */
// Authentication context: holds the current user + tokens, exposes login/register/logout,
// and wires the axios refresh interceptor to React state (logout on refresh failure).
import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { authApi } from '../api/authApi';
import { setAuthHandlers } from '../api/axiosClient';
import { decodeToken, tokenStorage } from '../utils/tokenStorage';

export const AuthContext = createContext(null);

function readInitialState() {
  const accessToken = tokenStorage.getAccessToken();
  const refreshToken = tokenStorage.getRefreshToken();
  const user = tokenStorage.getUser();
  // A refresh token is enough to restore the session; the interceptor will renew the access token.
  if (!refreshToken && !accessToken) return { user: null, isAuthenticated: false };
  return { user, isAuthenticated: Boolean(refreshToken || accessToken) };
}

export function AuthProvider({ children }) {
  const [state, setState] = useState(readInitialState);

  const persistSession = useCallback((authResponse) => {
    tokenStorage.setTokens(authResponse);
    tokenStorage.setUser(authResponse.user);
    setState({ user: authResponse.user, isAuthenticated: true });
    return authResponse.user;
  }, []);

  const clearSession = useCallback(() => {
    tokenStorage.clear();
    setState({ user: null, isAuthenticated: false });
  }, []);

  // Let the axios interceptor notify us about refreshed tokens / unrecoverable 401s.
  useEffect(() => {
    setAuthHandlers({
      onFailure: () => setState({ user: null, isAuthenticated: false }),
      onRefreshed: (data) => {
        if (data?.user) setState({ user: data.user, isAuthenticated: true });
      },
    });
    return () => setAuthHandlers({});
  }, []);

  const login = useCallback(
    async (email, password) => persistSession(await authApi.login({ email, password })),
    [persistSession],
  );

  const register = useCallback(
    async ({ fullName, email, password }) =>
      persistSession(await authApi.register({ fullName, email, password })),
    [persistSession],
  );

  const logout = useCallback(async () => {
    const refreshToken = tokenStorage.getRefreshToken();
    try {
      if (refreshToken) await authApi.logout(refreshToken);
    } catch {
      // Ignore network/401 errors: the local session is cleared regardless.
    } finally {
      clearSession();
    }
  }, [clearSession]);

  const updateUser = useCallback((user) => {
    tokenStorage.setUser(user);
    setState((s) => ({ ...s, user }));
  }, []);

  const value = useMemo(() => {
    const claims = decodeToken(tokenStorage.getAccessToken());
    return {
      ...state,
      role: state.user?.role || claims?.role || null,
      login,
      register,
      logout,
      updateUser,
    };
  }, [state, login, register, logout, updateUser]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used within an AuthProvider');
  return ctx;
}
