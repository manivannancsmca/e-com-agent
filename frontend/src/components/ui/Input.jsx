import { fieldClasses, labelClasses } from './formStyles.js';
import Icon from './Icon.jsx';

/**
 * A text field with a label.
 * Example: <Input id="email" label="Email" type="email" value={email} onChange={...} required />
 * Use `hideLabel` when the label is already visible elsewhere (e.g. a table header). Screen readers
 * still read the hidden label. `icon` puts an icon at the start of the field, e.g. icon="search".
 * Any other prop is passed on to the HTML <input>.
 */
export default function Input({
  id,
  label,
  hideLabel = false,
  icon,
  className = '',
  ...inputProps
}) {
  return (
    <div className={className}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : labelClasses}>
        {label}
      </label>
      <div className="relative">
        {icon && (
          <span className="pointer-events-none absolute inset-y-0 left-3 flex items-center text-slate-400">
            <Icon name={icon} className="size-5" />
          </span>
        )}
        <input id={id} className={`${fieldClasses} ${icon ? 'pl-10' : ''}`} {...inputProps} />
      </div>
    </div>
  );
}
