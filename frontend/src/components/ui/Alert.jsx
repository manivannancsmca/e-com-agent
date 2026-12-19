import Icon from './Icon.jsx';

// The colors and the icon of each type of message.
const TYPE_STYLES = {
  info: { classes: 'border-sky-200 bg-sky-50 text-sky-900', icon: 'info' },
  success: { classes: 'border-emerald-200 bg-emerald-50 text-emerald-900', icon: 'checkCircle' },
  warning: { classes: 'border-amber-200 bg-amber-50 text-amber-900', icon: 'warning' },
  error: { classes: 'border-red-200 bg-red-50 text-red-900', icon: 'xCircle' },
};

/**
 * A colored message box with an icon.
 * Example: <Alert type="success">Your order was placed.</Alert>
 */
export default function Alert({ type = 'info', className = '', children }) {
  const style = TYPE_STYLES[type];

  return (
    <div
      role={type === 'error' ? 'alert' : 'status'}
      className={`flex gap-3 rounded-xl border p-4 text-sm ${style.classes} ${className}`}
    >
      <Icon name={style.icon} className="mt-px size-5" />
      <div className="min-w-0 flex-1">{children}</div>
    </div>
  );
}
