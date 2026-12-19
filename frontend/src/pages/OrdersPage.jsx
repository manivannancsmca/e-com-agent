import { useState } from 'react';
import { Link } from 'react-router';
import { getOrders } from '../api/orderApi.js';
import ButtonLink from '../components/ui/ButtonLink.jsx';
import Card from '../components/ui/Card.jsx';
import EmptyState from '../components/ui/EmptyState.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Pagination from '../components/ui/Pagination.jsx';
import Select from '../components/ui/Select.jsx';
import StatusBadge from '../components/ui/StatusBadge.jsx';
import {
  cellClasses,
  headerCellClasses,
  rowClasses,
  tableClasses,
  tableHeadClasses,
} from '../components/ui/tableStyles.js';
import { ORDER_STATUSES, ROLES } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { formatDateTime, formatMoney, formatStatus } from '../utils/formatters.js';

/** Customers see their own orders; supervisors and admins see every order (the backend decides). */
export default function OrdersPage() {
  const { hasRole } = useAuth();
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const {
    data: orderPage,
    isLoading,
    error,
  } = useApiData(() => getOrders({ status, page }), [status, page]);

  const isCustomer = hasRole(ROLES.CUSTOMER);
  const orders = orderPage?.content || [];

  function handleStatusChange(event) {
    setStatus(event.target.value);
    setPage(0);
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={isCustomer ? 'My orders' : 'All orders'}
        description={
          isCustomer
            ? 'Follow your orders and ask for refunds.'
            : 'Every order of every customer. Open an order to move it to its next step.'
        }
        actions={
          <Select
            id="status"
            label="Status"
            value={status}
            onChange={handleStatusChange}
            className="w-56"
          >
            <option value="">All statuses</option>
            {ORDER_STATUSES.map((orderStatus) => (
              <option key={orderStatus} value={orderStatus}>
                {formatStatus(orderStatus)}
              </option>
            ))}
          </Select>
        }
      />

      <ErrorAlert error={error} />
      {isLoading && <LoadingSpinner message="Loading orders..." />}

      {!isLoading && !error && orders.length === 0 && (
        <EmptyState
          icon="inbox"
          title="No orders found"
          text={
            status
              ? 'There are no orders with this status.'
              : 'When an order is placed, it shows up here.'
          }
          action={isCustomer && !status && <ButtonLink to="/products">Start shopping</ButtonLink>}
        />
      )}

      {!isLoading && orders.length > 0 && (
        <Card padded={false} className="overflow-x-auto">
          <table className={tableClasses}>
            <thead className={tableHeadClasses}>
              <tr>
                <th className={headerCellClasses}>Order</th>
                {!isCustomer && <th className={headerCellClasses}>Customer ID</th>}
                <th className={headerCellClasses}>Date</th>
                <th className={headerCellClasses}>Status</th>
                <th className={headerCellClasses}>Items</th>
                <th className={`${headerCellClasses} text-right`}>Total</th>
              </tr>
            </thead>
            <tbody>
              {orders.map((order) => (
                <tr key={order.orderNumber} className={rowClasses}>
                  <td className={cellClasses}>
                    <Link
                      to={`/orders/${order.orderNumber}`}
                      className="font-semibold text-brand-600 hover:text-brand-800"
                    >
                      {order.orderNumber}
                    </Link>
                  </td>
                  {!isCustomer && (
                    <td className={`${cellClasses} text-slate-600`}>{order.customerId}</td>
                  )}
                  <td className={`${cellClasses} text-slate-600`}>
                    {formatDateTime(order.orderDate)}
                  </td>
                  <td className={cellClasses}>
                    <StatusBadge status={order.status} />
                  </td>
                  <td className={`${cellClasses} text-slate-600`}>{order.itemCount}</td>
                  <td className={`${cellClasses} text-right font-semibold text-slate-900`}>
                    {formatMoney(order.totalAmount, order.currency)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      )}

      <Pagination page={page} totalPages={orderPage?.totalPages || 0} onPageChange={setPage} />
    </div>
  );
}
