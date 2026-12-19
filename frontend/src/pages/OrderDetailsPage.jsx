import { useState } from 'react';
import { useLocation, useParams } from 'react-router';
import { getOrder } from '../api/orderApi.js';
import { getOrderRefunds } from '../api/refundApi.js';
import OrderItemsTable from '../components/orders/OrderItemsTable.jsx';
import OrderProgress from '../components/orders/OrderProgress.jsx';
import OrderStatusForm from '../components/orders/OrderStatusForm.jsx';
import Alert from '../components/ui/Alert.jsx';
import BackLink from '../components/ui/BackLink.jsx';
import Card from '../components/ui/Card.jsx';
import DetailItem from '../components/ui/DetailItem.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import StatusBadge from '../components/ui/StatusBadge.jsx';
import {
  cellClasses,
  headerCellClasses,
  rowClasses,
  tableClasses,
  tableHeadClasses,
} from '../components/ui/tableStyles.js';
import { NEXT_FULFILMENT_STATUS, REFUNDABLE_ORDER_STATUSES, ROLES } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { formatDate, formatDateTime, formatMoney } from '../utils/formatters.js';

/** Loads the order and the refund status of its lines at the same time. */
async function loadOrderWithRefunds(orderNumber) {
  const [order, refunds] = await Promise.all([getOrder(orderNumber), getOrderRefunds(orderNumber)]);
  return { order, refundLines: refunds.lines };
}

export default function OrderDetailsPage() {
  const { orderNumber } = useParams(); // from the URL: /orders/:orderNumber
  const location = useLocation();
  const { hasRole } = useAuth();
  // The cart page sends a message here after placing the order.
  const [successMessage, setSuccessMessage] = useState(location.state?.successMessage || '');
  const { data, isLoading, error, reload } = useApiData(
    () => loadOrderWithRefunds(orderNumber),
    [orderNumber],
  );

  /** Called after a refund request or a status change: show what happened and load the order again. */
  function handleOrderChanged(message) {
    setSuccessMessage(message);
    reload();
  }

  if (isLoading) {
    return <LoadingSpinner />;
  }
  if (error) {
    return <ErrorAlert error={error} />;
  }

  const { order, refundLines } = data;
  const isAdmin = hasRole(ROLES.ADMIN);
  const isStaff = isAdmin || hasRole(ROLES.SUPERVISOR);
  const canRequestRefunds =
    hasRole(ROLES.CUSTOMER) && REFUNDABLE_ORDER_STATUSES.includes(order.status);
  const nextStatus = NEXT_FULFILMENT_STATUS[order.status];

  return (
    <div className="space-y-6">
      <BackLink to="/orders">Back to orders</BackLink>

      <PageHeader
        title={`Order ${order.orderNumber}`}
        badge={<StatusBadge status={order.status} />}
        description={`Placed on ${formatDateTime(order.orderDate)}`}
      />

      {successMessage && <Alert type="success">{successMessage}</Alert>}

      <OrderProgress status={order.status} />

      <Card>
        <dl className="grid grid-cols-2 gap-6 md:grid-cols-4">
          <DetailItem label="Total">{formatMoney(order.totalAmount, order.currency)}</DetailItem>
          <DetailItem label="Expected delivery">
            {formatDate(order.expectedDeliveryDate)}
          </DetailItem>
          <DetailItem label="Shipped">{formatDateTime(order.shippedAt)}</DetailItem>
          <DetailItem label="Delivered">{formatDateTime(order.deliveredAt)}</DetailItem>
          {isStaff && <DetailItem label="Customer ID">{order.customerId}</DetailItem>}
          {order.cancellationReason && (
            <DetailItem label="Cancellation reason">{order.cancellationReason}</DetailItem>
          )}
        </dl>
      </Card>

      {isAdmin && nextStatus && (
        <OrderStatusForm
          orderNumber={order.orderNumber}
          nextStatus={nextStatus}
          onUpdated={handleOrderChanged}
        />
      )}

      <OrderItemsTable
        order={order}
        refundLines={refundLines}
        canRequestRefunds={canRequestRefunds}
        onRefundRequested={handleOrderChanged}
      />

      <Card padded={false} className="overflow-x-auto">
        <h2 className="px-6 pt-5 pb-4 text-lg font-semibold text-slate-900">Payments</h2>
        {order.payments.length === 0 ? (
          <p className="px-6 pb-6 text-sm text-slate-500">No payments.</p>
        ) : (
          <table className={tableClasses}>
            <thead className={tableHeadClasses}>
              <tr>
                <th className={headerCellClasses}>Date</th>
                <th className={headerCellClasses}>Reference</th>
                <th className={headerCellClasses}>Amount</th>
                <th className={headerCellClasses}>Status</th>
              </tr>
            </thead>
            <tbody>
              {order.payments.map((payment) => (
                <tr key={payment.providerReference || payment.createdAt} className={rowClasses}>
                  <td className={`${cellClasses} text-slate-600`}>
                    {formatDateTime(payment.createdAt)}
                  </td>
                  <td className={`${cellClasses} font-mono text-xs text-slate-600`}>
                    {payment.providerReference || '-'}
                  </td>
                  <td className={`${cellClasses} font-medium`}>
                    {formatMoney(payment.amount, payment.currency)}
                  </td>
                  <td className={cellClasses}>
                    <StatusBadge status={payment.status} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
    </div>
  );
}
