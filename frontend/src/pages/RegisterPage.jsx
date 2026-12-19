import { useState } from 'react';
import { Link, Navigate } from 'react-router';
import { register } from '../api/authApi.js';
import AuthCard from '../components/AuthCard.jsx';
import Button from '../components/ui/Button.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Input from '../components/ui/Input.jsx';
import { useAuth } from '../context/AuthContext.jsx';

export default function RegisterPage() {
  const { user, login } = useAuth();
  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState(null);

  async function handleSubmit(event) {
    event.preventDefault();
    setIsSubmitting(true);
    setError(null);
    try {
      await register({ fullName: fullName.trim(), email: email.trim(), password });
      // Registering does not sign in, so we sign in with the same details.
      await login(email.trim(), password);
    } catch (registerError) {
      setError(registerError);
    } finally {
      setIsSubmitting(false);
    }
  }

  // New accounts are customers, so they start on the products page.
  if (user) {
    return <Navigate to="/products" replace />;
  }

  return (
    <AuthCard title="Create your account" subtitle="It only takes a minute.">
      <ErrorAlert error={error} className="mb-6" />

      {/* The limits match the user service: name up to 120, password 8 to 72 characters. */}
      <form onSubmit={handleSubmit} className="space-y-5">
        <Input
          id="full-name"
          label="Full name"
          autoComplete="name"
          placeholder="Ada Lovelace"
          maxLength={120}
          value={fullName}
          onChange={(event) => setFullName(event.target.value)}
          required
        />
        <Input
          id="email"
          label="Email"
          type="email"
          autoComplete="email"
          placeholder="you@example.com"
          maxLength={254}
          value={email}
          onChange={(event) => setEmail(event.target.value)}
          required
        />
        <Input
          id="password"
          label="Password"
          type="password"
          autoComplete="new-password"
          placeholder="At least 8 characters"
          minLength={8}
          maxLength={72}
          value={password}
          onChange={(event) => setPassword(event.target.value)}
          required
        />
        <Button type="submit" disabled={isSubmitting} className="w-full">
          {isSubmitting ? 'Creating account...' : 'Create account'}
        </Button>
      </form>

      <p className="mt-8 text-center text-sm text-slate-600">
        Already registered?{' '}
        <Link to="/login" className="font-semibold text-brand-600 hover:text-brand-700">
          Sign in
        </Link>
      </p>
    </AuthCard>
  );
}
