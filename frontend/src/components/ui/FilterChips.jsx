/**
 * A row of round buttons to pick one option, e.g. a category or a status. The chosen one is dark.
 * Example:
 *   <FilterChips
 *     label="Category"
 *     options={[{ value: '', label: 'All' }, { value: 'books', label: 'Books' }]}
 *     value={categoryCode}
 *     onChange={setCategoryCode}
 *   />
 */
export default function FilterChips({ label, options, value, onChange }) {
  return (
    <div role="group" aria-label={label} className="flex flex-wrap gap-2">
      {options.map((option) => {
        const isSelected = option.value === value;
        return (
          <button
            key={option.value}
            type="button"
            aria-pressed={isSelected}
            onClick={() => onChange(option.value)}
            className={`rounded-full px-4 py-2 text-sm font-medium transition focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-600 ${
              isSelected
                ? 'bg-slate-900 text-white shadow-sm'
                : 'bg-white text-slate-700 ring-1 ring-slate-200 ring-inset hover:bg-slate-50 hover:ring-slate-300'
            }`}
          >
            {option.label}
          </button>
        );
      })}
    </div>
  );
}
