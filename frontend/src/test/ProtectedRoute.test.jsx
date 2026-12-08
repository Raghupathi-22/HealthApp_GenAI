import { screen } from '@testing-library/react';
import { Route, Routes, useLocation } from 'react-router-dom';
import ProtectedRoute from '../components/common/ProtectedRoute';
import { renderWithProviders } from './testUtils';

function LoginProbe() {
  const location = useLocation();
  return <div>Login screen (from {location.state?.from?.pathname})</div>;
}

const routes = (
  <Routes>
    <Route path="/login" element={<LoginProbe />} />
    <Route path="/" element={<div>Home</div>} />
    <Route
      path="/reports"
      element={
        <ProtectedRoute>
          <div>Secret reports</div>
        </ProtectedRoute>
      }
    />
    <Route
      path="/admin"
      element={
        <ProtectedRoute roles={['ADMIN']}>
          <div>Admin area</div>
        </ProtectedRoute>
      }
    />
  </Routes>
);

describe('ProtectedRoute', () => {
  it('redirects unauthenticated users to /login preserving the original location', () => {
    renderWithProviders(routes, { route: '/reports', auth: { isAuthenticated: false, user: null, role: null } });
    expect(screen.getByText('Login screen (from /reports)')).toBeInTheDocument();
    expect(screen.queryByText('Secret reports')).not.toBeInTheDocument();
  });

  it('renders children for authenticated users', () => {
    renderWithProviders(routes, { route: '/reports' });
    expect(screen.getByText('Secret reports')).toBeInTheDocument();
  });

  it('redirects to home when the role is not allowed', () => {
    renderWithProviders(routes, { route: '/admin', auth: { role: 'PATIENT' } });
    expect(screen.getByText('Home')).toBeInTheDocument();
  });
});
