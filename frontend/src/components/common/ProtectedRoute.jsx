// Route guard: renders children (or nested routes) only for authenticated users,
// optionally restricted to specific roles. Otherwise redirects to /login, keeping the
// originally requested location in router state so login can send the user back.
import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';

export default function ProtectedRoute({ children, roles }) {
  const { isAuthenticated, role } = useAuth();
  const location = useLocation();

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }
  if (roles?.length && !roles.includes(role)) {
    return <Navigate to="/" replace />;
  }
  return children ?? <Outlet />;
}
