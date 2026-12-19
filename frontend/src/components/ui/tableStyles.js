// Tailwind classes shared by every table, so all tables look the same.
// Put the table in <Card padded={false} className="overflow-x-auto"> to get a box with a header band:
//
//   <table className={tableClasses}>
//     <thead className={tableHeadClasses}>
//       <tr><th className={headerCellClasses}>Name</th></tr>
//     </thead>
//     <tbody>
//       <tr className={rowClasses}><td className={cellClasses}>Ada</td></tr>
//     </tbody>
//   </table>

//
// On a phone a wide table scrolls sideways inside its card. Cells do not wrap, so a date stays
// on one line. Give a cell with long free text (a description, a comment) `whitespace-normal`.

// `relative` keeps hidden screen-reader text (class sr-only) inside the scrolling card.
export const tableClasses = 'relative w-full text-left text-sm';

export const tableHeadClasses =
  'border-b border-slate-200 bg-slate-50 text-xs font-semibold tracking-wide text-slate-500 uppercase';

export const headerCellClasses = 'px-4 py-3 whitespace-nowrap first:pl-6 last:pr-6';

export const rowClasses =
  'border-b border-slate-100 transition-colors last:border-0 hover:bg-slate-50/70';

export const cellClasses = 'px-4 py-4 align-middle whitespace-nowrap first:pl-6 last:pr-6';
