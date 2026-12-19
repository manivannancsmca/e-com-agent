import { Navigate, Route, Routes } from 'react-router';
import Navbar from './components/Navbar.jsx';
import ProtectedRoute from './components/ProtectedRoute.jsx';
import { pageWidthClasses } from './components/ui/layoutStyles.js';
import LoadingSpinner from './components/ui/LoadingSpinner.jsx';
import { config } from './config.js';
import { ROLES } from './constants.js';
import { useAuth } from './context/AuthContext.jsx';
import AdminAiBudgetPage from './pages/admin/AdminAiBudgetPage.jsx';
import AdminCategoriesPage from './pages/admin/AdminCategoriesPage.jsx';
import AdminProductCreatePage from './pages/admin/AdminProductCreatePage.jsx';
import AdminProductEditPage from './pages/admin/AdminProductEditPage.jsx';
import AdminProductsPage from './pages/admin/AdminProductsPage.jsx';
import AdminUsersPage from './pages/admin/AdminUsersPage.jsx';
import AssistantPage from './pages/AssistantPage.jsx';
import CartPage from './pages/CartPage.jsx';
import EscalationDetailsPage from './pages/EscalationDetailsPage.jsx';
import EscalationsPage from './pages/EscalationsPage.jsx';
import HelpPage from './pages/HelpPage.jsx';
import LoginPage from './pages/LoginPage.jsx';
import NotFoundPage from './pages/NotFoundPage.jsx';
import NotificationsPage from './pages/NotificationsPage.jsx';
import OrderDetailsPage from './pages/OrderDetailsPage.jsx';
import OrdersPage from './pages/OrdersPage.jsx';
import ProductDetailsPage from './pages/ProductDetailsPage.jsx';
import ProductsPage from './pages/ProductsPage.jsx';
import ProfilePage from './pages/ProfilePage.jsx';
import RefundApprovalsPage from './pages/RefundApprovalsPage.jsx';
import RegisterPage from './pages/RegisterPage.jsx';

const CURRENT_YEAR = new Date().getFullYear(); // for the footer

/**
 * The page layout and the list of all pages (routes).
 * To add a page, put its <Route> in the group of users who may open it.
 */
export default function App() {
  const { isLoading } = useAuth();

  // While a saved sign-in is being checked, show a spinner instead of briefly showing the sign-in page.
  if (isLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <LoadingSpinner />
      </div>
    );
  }

  return (
    <div className="flex min-h-screen flex-col bg-slate-50 text-slate-900 antialiased">
      <Navbar />
      <main className={`${pageWidthClasses} flex-1 py-8`}>
        <Routes>
          {/* Everyone */}
          <Route path="/" element={<Navigate to="/products" replace />} />
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/products" element={<ProductsPage />} />
          <Route path="/products/:sku" element={<ProductDetailsPage />} />

          {/* Every signed-in user */}
          <Route element={<ProtectedRoute />}>
            <Route path="/orders" element={<OrdersPage />} />
            <Route path="/orders/:orderNumber" element={<OrderDetailsPage />} />
            <Route path="/help" element={<HelpPage />} />
            <Route path="/notifications" element={<NotificationsPage />} />
            <Route path="/profile" element={<ProfilePage />} />
          </Route>

          {/* Customers */}
          <Route element={<ProtectedRoute allowedRoles={[ROLES.CUSTOMER]} />}>
            <Route path="/cart" element={<CartPage />} />
            <Route path="/assistant" element={<AssistantPage />} />
          </Route>

          {/* Supervisors and admins */}
          <Route element={<ProtectedRoute allowedRoles={[ROLES.SUPERVISOR, ROLES.ADMIN]} />}>
            <Route path="/approvals" element={<RefundApprovalsPage />} />
            <Route path="/escalations" element={<EscalationsPage />} />
            <Route path="/escalations/:escalationId" element={<EscalationDetailsPage />} />
          </Route>

          {/* Admins */}
          <Route element={<ProtectedRoute allowedRoles={[ROLES.ADMIN]} />}>
            <Route path="/admin/users" element={<AdminUsersPage />} />
            <Route path="/admin/users/:userId/ai-budget" element={<AdminAiBudgetPage />} />
            <Route path="/admin/products" element={<AdminProductsPage />} />
            <Route path="/admin/products/new" element={<AdminProductCreatePage />} />
            <Route path="/admin/products/:sku/edit" element={<AdminProductEditPage />} />
            <Route path="/admin/categories" element={<AdminCategoriesPage />} />
          </Route>

          <Route path="*" element={<NotFoundPage />} />
        </Routes>
      </main>

      <footer className="border-t border-slate-200 bg-white">
        <div className={`${pageWidthClasses} py-6 text-sm text-slate-500`}>
          &copy; {CURRENT_YEAR} {config.appName}
        </div>
      </footer>
    </div>
  );
}
