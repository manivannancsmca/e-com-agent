/**
 * A white box with rounded corners, used to group related content on a page.
 * Use padded={false} when the content brings its own spacing, e.g. a table that should reach the edges.
 */
export default function Card({ padded = true, className = '', children }) {
  return (
    <div
      className={`rounded-2xl border border-slate-200 bg-white shadow-xs ${padded ? 'p-6' : ''} ${className}`}
    >
      {children}
    </div>
  );
}
