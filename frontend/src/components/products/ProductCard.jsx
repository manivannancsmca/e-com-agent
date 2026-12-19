import { Link } from 'react-router';
import { formatMoney } from '../../utils/formatters.js';
import ProductImage from './ProductImage.jsx';

// With this many pieces or fewer left, the card says "Only 2 left" to help customers decide.
const LOW_STOCK_LEVEL = 3;

/** One product in the product grid. Clicking it opens the product page. */
export default function ProductCard({ product }) {
  return (
    <Link
      to={`/products/${product.sku}`}
      className="group flex flex-col overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-xs transition hover:-translate-y-1 hover:shadow-lg focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-600"
    >
      <div className="overflow-hidden">
        <ProductImage
          categoryCode={product.categoryCode}
          className="transition duration-300 group-hover:scale-105"
        />
      </div>
      <div className="flex flex-1 flex-col p-5">
        <p className="text-xs font-semibold tracking-wide text-brand-600 uppercase">
          {product.categoryCode}
        </p>
        <h2 className="mt-1 line-clamp-2 font-semibold text-slate-900 group-hover:text-brand-700">
          {product.name}
        </h2>
        <div className="mt-auto flex items-end justify-between gap-3 pt-4">
          <p className="text-lg font-bold text-slate-900">
            {formatMoney(product.price, product.currency)}
          </p>
          <StockLabel product={product} />
        </div>
      </div>
    </Link>
  );
}

function StockLabel({ product }) {
  if (!product.inStock) {
    return <span className="text-xs font-medium text-red-600">Out of stock</span>;
  }
  if (product.availableQuantity <= LOW_STOCK_LEVEL) {
    return (
      <span className="text-xs font-medium text-amber-600">
        Only {product.availableQuantity} left
      </span>
    );
  }
  return <span className="text-xs font-medium text-emerald-600">In stock</span>;
}
