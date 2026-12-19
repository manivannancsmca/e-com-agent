// The shop has no product photos yet, so every category gets its own picture: an emoji on a colored
// background. A category that is not in this list (e.g. a new one) gets the box.
const CATEGORY_LOOKS = {
  electronics: { emoji: '💻', colors: 'from-sky-100 to-indigo-200' },
  books: { emoji: '📚', colors: 'from-amber-100 to-orange-200' },
  'home-kitchen': { emoji: '🍳', colors: 'from-rose-100 to-pink-200' },
  'gift-cards': { emoji: '🎁', colors: 'from-fuchsia-100 to-purple-200' },
  'digital-downloads': { emoji: '💾', colors: 'from-emerald-100 to-teal-200' },
  software: { emoji: '💿', colors: 'from-cyan-100 to-blue-200' },
};
const DEFAULT_LOOK = { emoji: '📦', colors: 'from-slate-100 to-slate-200' };

const SIZE_CLASSES = {
  xs: 'size-10 rounded-lg text-xl',
  sm: 'size-16 rounded-xl text-3xl',
  md: 'aspect-[4/3] w-full text-6xl',
  lg: 'aspect-[4/3] w-full rounded-3xl text-9xl',
};

/**
 * The picture of a product, chosen by its category.
 * Example: <ProductImage categoryCode="books" size="sm" />
 */
export default function ProductImage({ categoryCode, size = 'md', className = '' }) {
  const look = CATEGORY_LOOKS[categoryCode] || DEFAULT_LOOK;

  return (
    <div
      aria-hidden="true"
      className={`flex shrink-0 items-center justify-center bg-linear-to-br ${look.colors} ${SIZE_CLASSES[size]} ${className}`}
    >
      {look.emoji}
    </div>
  );
}
