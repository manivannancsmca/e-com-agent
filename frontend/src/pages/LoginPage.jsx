import { useState } from 'react';
import { Link, Navigate, useLocation, useSearchParams } from 'react-router';
import AuthCard from '../components/AuthCard.jsx';
import Alert from '../components/ui/Alert.jsx';
import Button from '../components/ui/Button.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Input from '../components/ui/Input.jsx';
import { ROLES } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';

export default function LoginPage() {
  const { user, login } = useAuth();
  const location = useLocation();
  const [searchParams] = useSearchParams();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState(null);

  async function handleSubmit(event) {
    event.preventDefault(); // stop the browser from reloading the page
    setIsSubmitting(true);
    setError(null);
    try {
      await login(email, password);
      // No navigation needed here: `user` is now set, so the check below sends the user on.
    } catch (loginError) {
      setError(loginError);
    } finally {
      setIsSubmitting(false);
    }
  }

  // Signed in: go to the page the user wanted to open (see ProtectedRoute), or to their home page.
  if (user) {
    return <Navigate to={location.state?.from || getHomePath(user)} replace />;
  }

  return (
    <AuthCard title="Welcome back" subtitle="Sign in to your account to continue.">
      {searchParams.get('sessionExpired') && (
        <Alert type="info" className="mb-6">
          Your session has expired. Please sign in again.
        </Alert>
      )}
      <ErrorAlert error={error} className="mb-6" />

      <form onSubmit={handleSubmit} className="space-y-5">
        <Input
          id="email"
          label="Email"
          type="email"
          autoComplete="email"
          placeholder="you@example.com"
          value={email}
          onChange={(event) => setEmail(event.target.value)}
          required
        />
        <Input
          id="password"
          label="Password"
          type="password"
          autoComplete="current-password"
          value={password}
          onChange={(event) => setPassword(event.target.value)}
          required
        />
        <Button type="submit" disabled={isSubmitting} className="w-full">
          {isSubmitting ? 'Signing in...' : 'Sign in'}
        </Button>
      </form>

      <p className="mt-8 text-center text-sm text-slate-600">
        No account yet?{' '}
        <Link to="/register" className="font-semibold text-brand-600 hover:text-brand-700">
          Create one for free
        </Link>
      </p>
    </AuthCard>
  );
}

/** The first page after signing in, depending on what the user mostly does. */
function getHomePath(user) {
  if (user.roles.includes(ROLES.ADMIN)) {
    return '/orders';
  }
  if (user.roles.includes(ROLES.SUPERVISOR)) {
    return '/approvals';
  }
  return '/products';
}
