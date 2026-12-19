/**
 * A checkbox with its label on the right.
 * Example: <Checkbox id="active" label="Active" checked={isActive} onChange={...} />
 * Any other prop is passed on to the HTML <input>.
 */
export default function Checkbox({ id, label, className = '', ...inputProps }) {
  return (
    <label
      htmlFor={id}
      className={`inline-flex cursor-pointer items-center gap-2.5 text-sm text-slate-700 ${className}`}
    >
      <input
        id={id}
        type="checkbox"
        className="size-4 cursor-pointer rounded border-slate-300 accent-brand-600 disabled:cursor-not-allowed"
        {...inputProps}
      />
      {label}
    </label>
  );
}
