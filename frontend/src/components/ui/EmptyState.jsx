import Icon from './Icon.jsx';

/**
 * A friendly message for an empty list, with an icon and an optional button.
 * Example:
 *   <EmptyState
 *     icon="cart"
 *     title="Your cart is empty"
 *     text="Find something you like in the shop."
 *     action={<ButtonLink to="/products">Browse products</ButtonLink>}
 *   />
 */
export default function EmptyState({ icon = 'inbox', title, text, action }) {
  return (
    <div className="rounded-2xl border border-dashed border-slate-300 bg-white px-6 py-14 text-center">
      <div className="mx-auto flex size-12 items-center justify-center rounded-full bg-brand-50 text-brand-600">
        <Icon name={icon} className="size-6" />
      </div>
      <h2 className="mt-4 text-base font-semibold text-slate-900">{title}</h2>
      {text && <p className="mx-auto mt-1 max-w-md text-sm text-slate-500">{text}</p>}
      {action && <div className="mt-6">{action}</div>}
    </div>
  );
}
