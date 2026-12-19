import Button from './Button.jsx';
import Icon from './Icon.jsx';

/**
 * "Previous" and "Next" buttons for lists that the backend sends one page at a time.
 * `page` starts at 0, like in the backend. Shows nothing when there is only one page.
 */
export default function Pagination({ page, totalPages, onPageChange }) {
  if (totalPages <= 1) {
    return null;
  }

  return (
    <nav aria-label="Pages" className="flex items-center justify-between gap-4">
      <Button variant="secondary" disabled={page === 0} onClick={() => onPageChange(page - 1)}>
        <Icon name="chevronLeft" className="size-4" />
        Previous
      </Button>
      <span className="text-sm text-slate-600">
        Page <span className="font-semibold text-slate-900">{page + 1}</span> of{' '}
        <span className="font-semibold text-slate-900">{totalPages}</span>
      </span>
      <Button
        variant="secondary"
        disabled={page >= totalPages - 1}
        onClick={() => onPageChange(page + 1)}
      >
        Next
        <Icon name="chevronRight" className="size-4" />
      </Button>
    </nav>
  );
}
