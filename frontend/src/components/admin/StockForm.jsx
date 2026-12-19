import { useState } from 'react';
import { updateStock } from '../../api/catalogApi.js';
import { formatDate } from '../../utils/formatters.js';
import Alert from '../ui/Alert.jsx';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Input from '../ui/Input.jsx';

/**
 * Shows a product's stock and lets the admin enter a new count, e.g. after a delivery or a stock take.
 * `initialStock` is { onHand, reserved, available, expectedRestockDate } from getStock.
 */
export default function StockForm({ sku, initialStock }) {
  const [stock, setStock] = useState(initialStock); // the latest figures from the server
  const [onHand, setOnHand] = useState(String(initialStock.onHand));
  const [expectedRestockDate, setExpectedRestockDate] = useState(
    initialStock.expectedRestockDate || '',
  );
  const [isSaving, setIsSaving] = useState(false);
  const [isSaved, setIsSaved] = useState(false);
  const [error, setError] = useState(null);

  async function handleSubmit(event) {
    event.preventDefault();
    setIsSaving(true);
    setIsSaved(false);
    setError(null);
    try {
      const updatedStock = await updateStock(sku, {
        onHand: Number(onHand),
        expectedRestockDate,
      });
      setStock(updatedStock);
      setIsSaved(true);
    } catch (saveError) {
      setError(saveError); // e.g. the new count is lower than what is already reserved
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <Card className="space-y-6">
      <div>
        <h2 className="text-lg font-semibold text-slate-900">Stock</h2>
        <p className="mt-1 text-sm text-slate-600">
          Reserved items are held for orders that are being placed. Customers can buy what is
          available: on hand minus reserved.
        </p>
      </div>

      <dl className="grid grid-cols-2 gap-4 md:grid-cols-4">
        <StockFigure label="On hand" value={stock.onHand} />
        <StockFigure label="Reserved" value={stock.reserved} />
        <StockFigure label="Available" value={stock.available} isHighlighted />
        <StockFigure label="Expected restock" value={formatDate(stock.expectedRestockDate)} />
      </dl>

      <form onSubmit={handleSubmit} className="flex flex-wrap items-end gap-4">
        <Input
          id="on-hand"
          label="New count on hand"
          type="number"
          min="0"
          step="1"
          value={onHand}
          onChange={(event) => setOnHand(event.target.value)}
          required
          className="w-44"
        />
        <Input
          id="expected-restock-date"
          label="Expected restock (optional)"
          type="date"
          value={expectedRestockDate}
          onChange={(event) => setExpectedRestockDate(event.target.value)}
        />
        <Button type="submit" disabled={isSaving}>
          {isSaving ? 'Saving...' : 'Save stock'}
        </Button>
      </form>

      {isSaved && <Alert type="success">The stock was saved.</Alert>}
      <ErrorAlert error={error} />
    </Card>
  );
}

/** One number in a small tile, e.g. "Reserved: 2". */
function StockFigure({ label, value, isHighlighted = false }) {
  return (
    <div className={`rounded-xl p-4 ${isHighlighted ? 'bg-brand-50' : 'bg-slate-50'}`}>
      <dt className="text-xs font-medium tracking-wide text-slate-500 uppercase">{label}</dt>
      <dd
        className={`mt-1 text-2xl font-bold ${isHighlighted ? 'text-brand-700' : 'text-slate-900'}`}
      >
        {value}
      </dd>
    </div>
  );
}
