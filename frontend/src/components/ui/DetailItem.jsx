/**
 * One "label: value" pair, e.g. "Total: $49.99". Put several inside a <dl> element.
 * Example: <dl><DetailItem label="Total">{formatMoney(total, currency)}</DetailItem></dl>
 */
export default function DetailItem({ label, children }) {
  return (
    <div>
      <dt className="text-xs font-medium tracking-wide text-slate-500 uppercase">{label}</dt>
      <dd className="mt-1 text-sm font-medium text-slate-900">{children}</dd>
    </div>
  );
}
