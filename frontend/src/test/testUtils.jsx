// Test helper: renders a component inside the same providers the app uses
// (theme, React Query, notistack, router). Auth is injected via a mock context value.
import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { SnackbarProvider } from 'notistack';
import { ThemeProvider } from '@mui/material/styles';
import { createAppTheme } from '../theme/theme';
import { AuthContext } from '../context/AuthContext';

export const defaultAuth = {
  user: { id: 'u1', fullName: 'Demo Patient', email: 'demo@healthai.com', role: 'PATIENT' },
  isAuthenticated: true,
  role: 'PATIENT',
  login: () => Promise.resolve(),
  register: () => Promise.resolve(),
  logout: () => Promise.resolve(),
  updateUser: () => {},
};

export function renderWithProviders(ui, { route = '/', auth = {}, queryClient } = {}) {
  const client =
    queryClient || new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  const authValue = { ...defaultAuth, ...auth };
  return {
    queryClient: client,
    ...render(
      <ThemeProvider theme={createAppTheme('light')}>
        <QueryClientProvider client={client}>
          <SnackbarProvider>
            <AuthContext.Provider value={authValue}>
              <MemoryRouter initialEntries={[route]}>{ui}</MemoryRouter>
            </AuthContext.Provider>
          </SnackbarProvider>
        </QueryClientProvider>
      </ThemeProvider>,
    ),
  };
}
