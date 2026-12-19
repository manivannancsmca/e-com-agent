import { Link } from 'react-router';
import Icon from './Icon.jsx';

/**
 * A small "← Back to ..." link at the top of a detail page.
 * Example: <BackLink to="/orders">Back to orders</BackLink>
 */
export default function BackLink({ to, children }) {
  return (
    <Link
      to={to}
      className="inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 transition hover:text-brand-700"
    >
      <Icon name="arrowLeft" className="size-4" />
      {children}
    </Link>
  );
}
