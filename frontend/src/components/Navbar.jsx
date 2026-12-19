import { useState } from 'react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router';
import { config } from '../config.js';
import { ROLES } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useCart } from '../context/CartContext.jsx';
import Avatar from './ui/Avatar.jsx';
import Button from './ui/Button.jsx';
import ButtonLink from './ui/ButtonLink.jsx';
import Icon from './ui/Icon.jsx';
import { pageWidthClasses } from './ui/layoutStyles.js';

/**
 * The bar at the top of every page. It only shows the links the signed-in user can use.
 * On small screens the links move into a menu that opens with the menu button.
 */
export default function Navbar() {
  const { user, logout, hasRole } = useAuth();
  const { itemCount, clearCart } = useCart();
  const navigate = useNavigate();
  const [isMenuOpen, setIsMenuOpen] = useState(false);

  const isCustomer = hasRole(ROLES.CUSTOMER);
  const isAdmin = hasRole(ROLES.ADMIN);
  const isStaff = isAdmin || hasRole(ROLES.SUPERVISOR);

  // The main links. `show` decides who sees each link. `alsoActiveOn` highlights a link on a
  // related page too: the categories page belongs to the catalog.
  const links = [
    { to: '/products', label: 'Products', show: true },
    { to: '/orders', label: 'Orders', show: Boolean(user) },
    { to: '/assistant', label: 'Assistant', show: isCustomer },
    { to: '/help', label: 'Help', show: Boolean(user) },
    { to: '/approvals', label: 'Approvals', show: isStaff },
    { to: '/escalations', label: 'Escalations', show: isStaff },
    { to: '/admin/products', label: 'Catalog', show: isAdmin, alsoActiveOn: '/admin/categories' },
    { to: '/admin/users', label: 'Users', show: isAdmin },
  ].filter((link) => link.show);

  function closeMenu() {
    setIsMenuOpen(false);
  }

  function handleLogout() {
    closeMenu();
    logout();
    clearCart(); // the next person on this computer should not see this cart
    navigate('/login');
  }

  return (
    <header className="sticky top-0 z-30 border-b border-slate-200/80 bg-white/85 backdrop-blur">
      <nav className={`${pageWidthClasses} flex h-16 items-center gap-6`}>
        <Link to="/products" onClick={closeMenu} className="flex items-center gap-2.5">
          {/* The logo is the same file as the icon in the browser tab. alt="" because the name is next to it. */}
          <img src="/favicon.svg" alt="" className="size-9" />
          <span className="text-lg font-bold tracking-tight whitespace-nowrap text-slate-900">
            {config.appName}
          </span>
        </Link>

        {/* Big screens: the links in a row */}
        <div className="hidden flex-1 items-center gap-1 lg:flex">
          {links.map((link) => (
            <NavItem key={link.to} link={link} />
          ))}
        </div>

        <div className="ml-auto flex items-center gap-1 sm:gap-2">
          {user && <IconLink to="/notifications" icon="bell" label="Notifications" />}
          {isCustomer && <IconLink to="/cart" icon="cart" label="Cart" count={itemCount} />}

          {user ? (
            <>
              {/* The links of an admin need a lot of space: small laptops show only the avatar, and a
                  long name is cut off (hover over it to see the full name). */}
              <Link
                to="/profile"
                title={user.fullName}
                className="ml-1 hidden items-center gap-2 rounded-full py-1 pr-3 pl-1 transition hover:bg-slate-100 sm:flex"
              >
                <Avatar name={user.fullName} size="sm" />
                <span className="max-w-40 truncate text-sm lg:hidden xl:block xl:max-w-24 2xl:max-w-40 font-medium text-slate-700">
                  {user.fullName}
                </span>
              </Link>
              {/* Hidden on small screens: "Sign out" is in the menu there. The div does the
                  hiding, because a Button always has its own display class (inline-flex). */}
              <div className="hidden lg:block">
                <Button variant="ghost" onClick={handleLogout}>
                  <Icon name="logout" className="size-4" />
                  Sign out
                </Button>
              </div>
            </>
          ) : (
            <>
              <ButtonLink to="/login" variant="ghost">
                Sign in
              </ButtonLink>
              <div className="hidden sm:block">
                <ButtonLink to="/register">Create account</ButtonLink>
              </div>
            </>
          )}

          <button
            type="button"
            onClick={() => setIsMenuOpen(!isMenuOpen)}
            aria-label={isMenuOpen ? 'Close menu' : 'Open menu'}
            aria-expanded={isMenuOpen}
            className="rounded-lg p-2 text-slate-600 transition hover:bg-slate-100 lg:hidden"
          >
            <Icon name={isMenuOpen ? 'close' : 'menu'} className="size-6" />
          </button>
        </div>
      </nav>

      {/* Small screens: the links in a list, shown after pressing the menu button */}
      {isMenuOpen && (
        <div className="space-y-1 border-t border-slate-200 bg-white px-4 py-3 shadow-sm lg:hidden">
          {links.map((link) => (
            <NavItem key={link.to} link={link} onClick={closeMenu} />
          ))}
          <div className="mt-2 space-y-1 border-t border-slate-100 pt-2">
            {user ? (
              <>
                <NavItem link={{ to: '/profile', label: 'My profile' }} onClick={closeMenu} />
                <button
                  type="button"
                  onClick={handleLogout}
                  className="block w-full rounded-lg px-3 py-2 text-left text-sm font-medium text-slate-600 hover:bg-slate-100"
                >
                  Sign out
                </button>
              </>
            ) : (
              <NavItem link={{ to: '/register', label: 'Create account' }} onClick={closeMenu} />
            )}
          </div>
        </div>
      )}
    </header>
  );
}

/** A navigation link with a soft background while its page is open. */
function NavItem({ link, onClick }) {
  const { pathname } = useLocation();

  return (
    <NavLink
      to={link.to}
      onClick={onClick}
      className={({ isActive }) => {
        const isCurrent = isActive || (link.alsoActiveOn && pathname.startsWith(link.alsoActiveOn));
        const colors = isCurrent
          ? 'bg-brand-50 text-brand-700'
          : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900';
        return `block rounded-lg px-3 py-2 text-sm font-medium transition ${colors}`;
      }}
    >
      {link.label}
    </NavLink>
  );
}

/** A round icon button that opens a page, with an optional count bubble (e.g. items in the cart). */
function IconLink({ to, icon, label, count = 0 }) {
  return (
    <NavLink
      to={to}
      aria-label={count > 0 ? `${label} (${count})` : label}
      title={label}
      className={({ isActive }) =>
        `relative rounded-full p-2 transition ${
          isActive
            ? 'bg-brand-50 text-brand-700'
            : 'text-slate-500 hover:bg-slate-100 hover:text-slate-800'
        }`
      }
    >
      <Icon name={icon} className="size-6" />
      {count > 0 && (
        <span className="absolute -top-0.5 -right-0.5 flex h-5 min-w-5 items-center justify-center rounded-full bg-brand-600 px-1 text-[11px] font-semibold text-white ring-2 ring-white">
          {count}
        </span>
      )}
    </NavLink>
  );
}
