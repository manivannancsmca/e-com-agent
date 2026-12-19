import { Link } from 'react-router';
import { buttonClasses } from './buttonStyles.js';

/**
 * A link to another page that looks like a Button.
 * Example: <ButtonLink to="/admin/products/new">New product</ButtonLink>
 * Any other prop (state, aria-label...) is passed on to the router's <Link>.
 */
export default function ButtonLink({
  to,
  variant = 'primary',
  size = 'md',
  className = '',
  children,
  ...linkProps
}) {
  return (
    <Link to={to} className={`${buttonClasses(variant, size)} ${className}`} {...linkProps}>
      {children}
    </Link>
  );
}
