import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { placeOrder } from '../api/orderApi.js';
import ProductImage from '../components/products/ProductImage.jsx';
import Button from '../components/ui/Button.jsx';
import ButtonLink from '../components/ui/ButtonLink.jsx';
import Card from '../components/ui/Card.jsx';
import EmptyState from '../components/ui/EmptyState.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Icon from '../components/ui/Icon.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import QuantitySelect from '../components/ui/QuantitySelect.jsx';
import { MAX_QUANTITY_PER_PRODUCT } from '../constants.js';
import { useCart } from '../context/CartContext.jsx';
import { formatCount, formatMoney } from '../utils/formatters.js';

export default function CartPage() {
  const { items, itemCount, updateQuantity, removeFromCart, clearCart } = useCart();
  const navigate = useNavigate();
  const [isPlacingOrder, setIsPlacingOrder] = useState(false);
  const [error, setError] = useState(null);
  // The last attempt whose answer never arrived: { key, cartText }. See handlePlaceOrder.
  const [unansweredAttempt, setUnansweredAttempt] = useState(null);

  async function handlePlaceOrder() {
    setIsPlacingOrder(true);
    setError(null);
    const orderLines = items.map((item) => ({ sku: item.sku, quantity: item.quantity }));
    const cartText = JSON.stringify(orderLines);
    // Same cart as an attempt whose answer was lost: send the same key, so that the server returns
    // that order (if it was placed) instead of placing and charging a second one.
    const idempotencyKey =
      unansweredAttempt?.cartText === cartText ? unansweredAttempt.key : crypto.randomUUID();
    try {
      const order = await placeOrder(orderLines, idempotencyKey);
      clearCart();
      navigate(`/orders/${order.orderNumber}`, {
        state: { successMessage: 'Thank you! Your order has been placed.' },
      });
    } catch (orderError) {
      setError(orderError); // e.g. not enough stock, or the payment was declined
      // status 0 means no answer arrived (timeout, no network): we do not know if the order was placed.
      setUnansweredAttempt(orderError.status === 0 ? { key: idempotencyKey, cartText } : null);
    } finally {
      setIsPlacingOrder(false);
    }
  }

  if (items.length === 0) {
    return (
      <div className="space-y-6">
        <PageHeader title="Your cart" />
        <EmptyState
          icon="cart"
          title="Your cart is empty"
          text="Find something you like in the shop and add it to your cart."
          action={<ButtonLink to="/products">Browse products</ButtonLink>}
        />
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <PageHeader title="Your cart" description={formatCount(itemCount, 'item')} />
      <ErrorAlert error={error} />

      <div className="grid items-start gap-6 lg:grid-cols-3">
        <Card padded={false} className="lg:col-span-2">
          <ul className="divide-y divide-slate-100">
            {items.map((item) => (
              <li key={item.sku} className="flex items-center gap-4 p-4 sm:p-6">
                <ProductImage categoryCode={item.categoryCode} size="sm" />
                {/* Phones: the name on top, the quantity and price below it. Wider screens: one row. */}
                <div className="flex min-w-0 flex-1 flex-col gap-3 sm:flex-row sm:items-center sm:gap-4">
                  <div className="min-w-0 flex-1">
                    <Link
                      to={`/products/${item.sku}`}
                      className="font-semibold text-slate-900 hover:text-brand-700"
                    >
                      {item.name}
                    </Link>
                    <p className="mt-0.5 text-sm text-slate-500">
                      {formatMoney(item.price, item.currency)} each
                    </p>
                  </div>
                  <div className="flex items-center gap-4">
                    <QuantitySelect
                      id={`quantity-${item.sku}`}
                      label={`Quantity of ${item.name}`}
                      hideLabel
                      max={MAX_QUANTITY_PER_PRODUCT}
                      value={item.quantity}
                      onChange={(quantity) => updateQuantity(item.sku, quantity)}
                      className="w-20"
                    />
                    <p className="flex-1 text-right font-semibold text-slate-900 sm:w-24 sm:flex-none">
                      {formatMoney(item.price * item.quantity, item.currency)}
                    </p>
                    <Button
                      variant="ghost"
                      onClick={() => removeFromCart(item.sku)}
                      aria-label={`Remove ${item.name}`}
                      title="Remove"
                      className="px-2.5"
                    >
                      <Icon name="trash" className="size-5" />
                    </Button>
                  </div>
                </div>
              </li>
            ))}
          </ul>
        </Card>

        <Card className="space-y-5 lg:sticky lg:top-24">
          <h2 className="text-lg font-semibold text-slate-900">Order summary</h2>
          <div className="space-y-2 border-t border-slate-100 pt-4">
            {calculateTotals(items).map(({ currency, amount }) => (
              <div key={currency} className="flex items-baseline justify-between gap-4">
                <span className="text-sm text-slate-600">Estimated total</span>
                <span className="text-xl font-bold text-slate-900">
                  {formatMoney(amount, currency)}
                </span>
              </div>
            ))}
          </div>
          <p className="text-xs text-slate-500">
            Prices and stock are checked again when you place the order.
          </p>
          <Button onClick={handlePlaceOrder} disabled={isPlacingOrder} className="w-full">
            {isPlacingOrder ? 'Placing order...' : 'Place order'}
          </Button>
          <Link
            to="/products"
            className="block text-center text-sm font-medium text-brand-600 hover:text-brand-700"
          >
            Continue shopping
          </Link>
        </Card>
      </div>
    </div>
  );
}

/**
 * Adds up the cart per currency, because amounts in different currencies must never be added together.
 * Returns e.g. [{ currency: 'USD', amount: 129.98 }].
 */
function calculateTotals(items) {
  const amountByCurrency = {};
  for (const item of items) {
    const currentAmount = amountByCurrency[item.currency] || 0;
    amountByCurrency[item.currency] = currentAmount + item.price * item.quantity;
  }
  return Object.entries(amountByCurrency).map(([currency, amount]) => ({ currency, amount }));
}
