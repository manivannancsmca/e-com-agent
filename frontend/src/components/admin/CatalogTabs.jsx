import { NavLink } from 'react-router';

/** The "Products | Categories" tabs at the top of the catalog pages. */
export default function CatalogTabs() {
  return (
    <nav className="inline-flex gap-1 rounded-xl bg-slate-200/60 p-1">
      <TabLink to="/admin/products">Products</TabLink>
      <TabLink to="/admin/categories">Categories</TabLink>
    </nav>
  );
}

function TabLink({ to, children }) {
  return (
    <NavLink
      to={to}
      end
      className={({ isActive }) =>
        `rounded-lg px-4 py-1.5 text-sm font-medium transition ${
          isActive ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600 hover:text-slate-900'
        }`
      }
    >
      {children}
    </NavLink>
  );
}
