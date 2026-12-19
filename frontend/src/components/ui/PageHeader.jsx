/**
 * The title at the top of a page, with an optional badge next to it, a short description below it
 * and buttons (or a filter) on the right.
 * Example:
 *   <PageHeader
 *     title="Orders"
 *     description="Everything you ordered."
 *     actions={<ButtonLink to="/products">Shop</ButtonLink>}
 *   />
 */
export default function PageHeader({ title, badge, description, actions }) {
  return (
    <div className="flex flex-wrap items-end justify-between gap-4">
      <div className="min-w-0">
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-2xl font-bold tracking-tight text-slate-900 sm:text-3xl">{title}</h1>
          {badge}
        </div>
        {description && <p className="mt-1.5 max-w-3xl text-slate-600">{description}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-end gap-3">{actions}</div>}
    </div>
  );
}
