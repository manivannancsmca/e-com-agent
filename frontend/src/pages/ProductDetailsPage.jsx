import { useState } from 'react';
import { Link, useLocation, useParams } from 'react-router';
import { getProduct } from '../api/catalogApi.js';
import ProductImage from '../components/products/ProductImage.jsx';
import Alert from '../components/ui/Alert.jsx';
import BackLink from '../components/ui/BackLink.jsx';
import Button from '../components/ui/Button.jsx';
import ButtonLink from '../components/ui/ButtonLink.jsx';
import Card from '../components/ui/Card.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Icon from '../components/ui/Icon.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import QuantitySelect from '../components/ui/QuantitySelect.jsx';
import { MAX_QUANTITY_PER_PRODUCT, ROLES } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useCart } from '../context/CartContext.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { formatDate, formatMoney } from '../utils/formatters.js';

export default function ProductDetailsPage() {
  const { sku } = useParams(); // from the URL: /products/:sku
  const { data: product, isLoading, error } = useApiData(() => getProduct(sku), [sku]);

  if (isLoading) {
    return <LoadingSpinner />;
  }
  if (error) {
    return <ErrorAlert error={error} />;
  }

  return (
    <div className="space-y-8">
      <BackLink to="/products">Back to products</BackLink>

      <div className="grid gap-8 lg:grid-cols-2 lg:gap-12">
        <ProductImage categoryCode={product.categoryCode} size="lg" />

        <div className="space-y-6">
          <div>
            <p className="text-sm font-semibold text-brand-600">{product.categoryName}</p>
            <h1 className="mt-1 text-3xl font-bold tracking-tight text-slate-900 sm:text-4xl">
              {product.name}
            </h1>
            <p className="mt-2 text-sm text-slate-500">SKU {product.sku}</p>
          </div>

          <BuyBox product={product} />

          {product.description && (
            <p className="leading-relaxed text-slate-600">{product.description}</p>
          )}
        </div>
      </div>

      {product.specifications.length > 0 && (
        <Card>
          <h2 className="text-lg font-semibold text-slate-900">Specifications</h2>
          <dl className="mt-4 grid gap-x-10 sm:grid-cols-2 2xl:grid-cols-3">
            {product.specifications.map((specification) => (
              <div
                key={specification.key}
                className="flex justify-between gap-4 border-b border-slate-100 py-3 text-sm"
              >
                <dt className="text-slate-500">{specification.key}</dt>
                <dd className="text-right font-medium text-slate-900">{specification.value}</dd>
              </div>
            ))}
          </dl>
        </Card>
      )}
    </div>
  );
}

/** Price, availability and the "Add to cart" button. */
function BuyBox({ product }) {
  const { user, hasRole } = useAuth();
  const { addToCart } = useCart();
  const location = useLocation();
  const [quantity, setQuantity] = useState(1);
  const [isAdded, setIsAdded] = useState(false);

  const { availability } = product;
  const maxQuantity = Math.min(availability.availableQuantity, MAX_QUANTITY_PER_PRODUCT);

  function handleAddToCart() {
    addToCart(product, quantity);
    setIsAdded(true);
  }

  return (
    <Card className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-3xl font-bold text-slate-900">
          {formatMoney(product.price, product.currency)}
        </p>
        {availability.inStock ? (
          <span className="rounded-full bg-emerald-50 px-3 py-1 text-sm font-medium text-emerald-700">
            In stock: {availability.availableQuantity} available
          </span>
        ) : (
          <span className="rounded-full bg-red-50 px-3 py-1 text-sm font-medium text-red-700">
            Out of stock
          </span>
        )}
      </div>

      {!availability.inStock && availability.expectedRestockDate && (
        <p className="text-sm text-slate-600">
          Expected back on {formatDate(availability.expectedRestockDate)}.
        </p>
      )}

      {/* Only customers can order. Visitors are asked to sign in; staff see no button. */}
      {!user && (
        <ButtonLink to="/login" state={{ from: location.pathname }} className="w-full">
          Sign in to buy this product
        </ButtonLink>
      )}

      {hasRole(ROLES.CUSTOMER) && availability.inStock && (
        <div className="flex items-end gap-3">
          <QuantitySelect
            id="quantity"
            max={maxQuantity}
            value={quantity}
            onChange={setQuantity}
            className="w-24"
          />
          <Button onClick={handleAddToCart} className="flex-1">
            <Icon name="cart" className="size-5" />
            Add to cart
          </Button>
        </div>
      )}

      {isAdded && (
        <Alert type="success">
          Added to your cart.{' '}
          <Link to="/cart" className="font-semibold underline">
            View cart
          </Link>
        </Alert>
      )}
    </Card>
  );
}
