import { useState } from 'react';
import { updateOrderStatus } from '../../api/orderApi.js';
import { formatStatus } from '../../utils/formatters.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Icon from '../ui/Icon.jsx';
import Input from '../ui/Input.jsx';

/** ADMIN only: moves an order to its next fulfilment step (processing, shipped, delivered). */
export default function OrderStatusForm({ orderNumber, nextStatus, onUpdated }) {
  const [expectedDeliveryDate, setExpectedDeliveryDate] = useState('');
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState(null);

  async function handleSubmit(event) {
    event.preventDefault();
    setIsSaving(true);
    setError(null);
    try {
      await updateOrderStatus(orderNumber, { status: nextStatus, expectedDeliveryDate });
      onUpdated(`The order is now "${formatStatus(nextStatus)}".`);
    } catch (updateError) {
      setError(updateError);
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <Card className="border-brand-200 bg-brand-50/40">
      <div className="mb-4 flex items-center gap-3">
        <span className="flex size-9 items-center justify-center rounded-lg bg-brand-100 text-brand-700">
          <Icon name="truck" className="size-5" />
        </span>
        <div>
          <h2 className="text-lg font-semibold text-slate-900">Fulfilment</h2>
          <p className="text-sm text-slate-600">
            Next step: {formatStatus(nextStatus).toLowerCase()}.
          </p>
        </div>
      </div>
      <ErrorAlert error={error} className="mb-4" />
      <form onSubmit={handleSubmit} className="flex flex-wrap items-end gap-4">
        {nextStatus !== 'DELIVERED' && (
          <Input
            id="expected-delivery-date"
            label="Expected delivery date (optional)"
            type="date"
            value={expectedDeliveryDate}
            onChange={(event) => setExpectedDeliveryDate(event.target.value)}
          />
        )}
        <Button type="submit" disabled={isSaving}>
          {isSaving ? 'Saving...' : `Mark as ${formatStatus(nextStatus).toLowerCase()}`}
        </Button>
      </form>
    </Card>
  );
}
