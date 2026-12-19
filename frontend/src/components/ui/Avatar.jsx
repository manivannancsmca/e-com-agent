const SIZE_CLASSES = {
  sm: 'size-8 text-xs',
  md: 'size-10 text-sm',
  lg: 'size-16 text-xl',
};

/**
 * A colored circle with the first letters of a name: "Ada Admin" shows "AA".
 * Example: <Avatar name={user.fullName} size="sm" />
 */
export default function Avatar({ name, size = 'md' }) {
  return (
    <span
      aria-hidden="true"
      className={`inline-flex shrink-0 items-center justify-center rounded-full bg-linear-to-br from-brand-500 to-violet-500 font-semibold text-white ${SIZE_CLASSES[size]}`}
    >
      {getInitials(name)}
    </span>
  );
}

/** getInitials('Ada Lovelace') returns "AL"; getInitials('Ada') returns "A". */
function getInitials(name = '') {
  return name
    .split(' ')
    .filter((word) => word !== '')
    .slice(0, 2)
    .map((word) => word[0].toUpperCase())
    .join('');
}
