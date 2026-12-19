import { useState } from 'react';
import { formatMoney } from '../../utils/formatters.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import StatusBadge from '../ui/StatusBadge.jsx';
import {
  cellClasses,
  headerCellClasses,
  rowClasses,
  tableClasses,
  tableHeadClasses,
} from '../ui/tableStyles.js';
import RefundRequestPanel from './RefundRequestPanel.jsx';

/**
 * The products of an order, with the refund status of each line.
 * When `canRequestRefunds` is true, lines without a refund get a "Request refund" button.
 */
export default function OrderItemsTable({
  order,
  refundLines,
  canRequestRefunds,
  onRefundRequested,
}) {
  // The SKU of the line whose refund form is open, or null when no form is open.
  const [refundSku, setRefundSku] = useState(null);

  function handleRefundRequested(message) {
    setRefundSku(null);
    onRefundRequested(message);
  }

  return (
    <Card padded={false}>
      <h2 className="px-6 pt-5 pb-4 text-lg font-semibold text-slate-900">Items</h2>
      <div className="overflow-x-auto">
        <table className={tableClasses}>
          <thead className={tableHeadClasses}>
            <tr>
              <th className={headerCellClasses}>Product</th>
              <th className={headerCellClasses}>Unit price</th>
              <th className={headerCellClasses}>Quantity</th>
              <th className={headerCellClasses}>Total</th>
              <th className={headerCellClasses}>Refund</th>
            </tr>
          </thead>
          <tbody>
            {order.items.map((item) => (
              <OrderItemRow
                key={item.sku}
                item={item}
                currency={order.currency}
                refundLine={refundLines.find((line) => line.sku === item.sku)}
                canRequestRefund={canRequestRefunds}
                onRequestRefund={() => setRefundSku(item.sku)}
              />
            ))}
          </tbody>
        </table>
      </div>

      {refundSku && (
        <div className="border-t border-slate-100 p-6">
          <RefundRequestPanel
            orderNumber={order.orderNumber}
            sku={refundSku}
            onClose={() => setRefundSku(null)}
            onRefundRequested={handleRefundRequested}
          />
        </div>
      )}
    </Card>
  );
}

function OrderItemRow({ item, currency, refundLine, canRequestRefund, onRequestRefund }) {
  const refundStatus = refundLine?.refundStatus || 'NOT_REQUESTED';
  // The supervisor's comment, e.g. why a refund was rejected.
  const decisionComment = refundLine?.refund?.decisionComment;

  return (
    <tr className={rowClasses}>
      <td className={cellClasses}>
        <p className="font-medium text-slate-900">{item.productName}</p>
        <p className="text-xs text-slate-500">{item.sku}</p>
      </td>
      <td className={`${cellClasses} text-slate-600`}>{formatMoney(item.unitPrice, currency)}</td>
      <td className={`${cellClasses} text-slate-600`}>{item.quantity}</td>
      <td className={`${cellClasses} font-medium`}>{formatMoney(item.lineTotal, currency)}</td>
      <td className={cellClasses}>
        <div className="flex flex-wrap items-center gap-3">
          <StatusBadge status={refundStatus} />
          {canRequestRefund && refundStatus === 'NOT_REQUESTED' && (
            <Button variant="secondary" size="sm" onClick={onRequestRefund}>
              Request refund
            </Button>
          )}
        </div>
        {decisionComment && (
          <p className="mt-1 max-w-xs text-xs whitespace-normal text-slate-500">
            {decisionComment}
          </p>
        )}
      </td>
    </tr>
  );
}
