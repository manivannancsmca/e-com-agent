// Tailwind classes shared by Button and ButtonLink, so links can look exactly like buttons.

const VARIANT_CLASSES = {
  primary: 'border-transparent bg-brand-600 text-white shadow-sm hover:bg-brand-700',
  secondary: 'border-slate-300 bg-white text-slate-700 shadow-xs hover:bg-slate-50',
  success: 'border-transparent bg-emerald-600 text-white shadow-sm hover:bg-emerald-700',
  danger: 'border-red-200 bg-red-50 text-red-700 hover:bg-red-100',
  // No background: for small actions such as an icon button or "Sign out".
  ghost: 'border-transparent text-slate-600 hover:bg-slate-100 hover:text-slate-900',
};

const SIZE_CLASSES = {
  md: 'px-4 py-2.5 text-sm',
  sm: 'px-3 py-1.5 text-xs',
};

/** Example: buttonClasses('secondary', 'sm') */
export function buttonClasses(variant = 'primary', size = 'md') {
  return `inline-flex items-center justify-center gap-2 rounded-lg border font-semibold whitespace-nowrap transition focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-600 disabled:cursor-not-allowed disabled:opacity-50 ${SIZE_CLASSES[size]} ${VARIANT_CLASSES[variant]}`;
}
