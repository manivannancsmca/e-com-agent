import { Navigate, Outlet, useLocation } from 'react-router';
import { useAuth } from '../context/AuthContext.jsx';
import ButtonLink from './ui/ButtonLink.jsx';
import EmptyState from './ui/EmptyState.jsx';

/**
 * Guards a group of pages in App.jsx. Only signed-in users get in; with `allowedRoles`, only users
 * who have one of those roles. <Outlet /> is where React Router shows the page of the group that
 * matches the address.
 *
 * This only hides pages. The real protection is in the backend, which checks every request.
 */
export default function ProtectedRoute({ allowedRoles }) {
  const { user, hasRole } = useAuth();
  const location = useLocation();

  if (!user) {
    // Go to the sign-in page, and remember this page so we can come back after signing in.
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  }

  if (allowedRoles && !allowedRoles.some((role) => hasRole(role))) {
    return (
      <EmptyState
        icon="lock"
        title="You do not have access to this page."
        text="This page is for other roles. If you think you need it, ask an administrator."
        action={<ButtonLink to="/products">Go to the products</ButtonLink>}
      />
    );
  }

  return <Outlet />;
}
