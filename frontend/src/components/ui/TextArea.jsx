import { fieldClasses, labelClasses } from './formStyles.js';

/**
 * A multi-line text field with a label.
 * Example: <TextArea id="reason" label="Reason" rows={3} value={reason} onChange={...} />
 * Use `hideLabel` when the purpose is clear without it. Screen readers still read the hidden label.
 */
export default function TextArea({
  id,
  label,
  hideLabel = false,
  className = '',
  ...textAreaProps
}) {
  return (
    <div className={className}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : labelClasses}>
        {label}
      </label>
      <textarea id={id} className={fieldClasses} {...textAreaProps} />
    </div>
  );
}
