import { fieldClasses, labelClasses } from './formStyles.js';

/**
 * A dropdown with a label. Put normal <option> elements inside it.
 * Example:
 *   <Select id="status" label="Status" value={status} onChange={...}>
 *     <option value="">All</option>
 *   </Select>
 * Use `hideLabel` when the label is already visible elsewhere (e.g. a table header). Screen readers
 * still read the hidden label.
 */
export default function Select({
  id,
  label,
  hideLabel = false,
  className = '',
  children,
  ...selectProps
}) {
  return (
    <div className={className}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : labelClasses}>
        {label}
      </label>
      <select id={id} className={fieldClasses} {...selectProps}>
        {children}
      </select>
    </div>
  );
}
