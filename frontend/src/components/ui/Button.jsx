import { buttonClasses } from './buttonStyles.js';

/**
 * A button in one of our standard styles: primary, secondary, success, danger or ghost.
 * `size` is "md" (default) or "sm" (for tables and other tight places).
 * Example: <Button variant="secondary" onClick={handleCancel}>Cancel</Button>
 * Any other prop (onClick, disabled, aria-label...) is passed on to the HTML <button>.
 * To go to another page, use ButtonLink instead.
 */
export default function Button({
  variant = 'primary',
  size = 'md',
  type = 'button',
  className = '',
  children,
  ...otherProps
}) {
  return (
    <button type={type} className={`${buttonClasses(variant, size)} ${className}`} {...otherProps}>
      {children}
    </button>
  );
}
