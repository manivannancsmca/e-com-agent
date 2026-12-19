import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { getCategories, getProduct, getStock, updateProduct } from '../../api/catalogApi.js';
import ProductForm from '../../components/admin/ProductForm.jsx';
import StockForm from '../../components/admin/StockForm.jsx';
import ProductImage from '../../components/products/ProductImage.jsx';
import Alert from '../../components/ui/Alert.jsx';
import BackLink from '../../components/ui/BackLink.jsx';
import ErrorAlert from '../../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../../components/ui/LoadingSpinner.jsx';
import StatusBadge from '../../components/ui/StatusBadge.jsx';
import { useApiData } from '../../hooks/useApiData.js';
import { productToFormValues, toUpdateProductRequest } from '../../utils/productForm.js';

/** Loads everything the page shows at the same time. */
async function loadProductPage(sku) {
  const [product, categories, stock] = await Promise.all([
    getProduct(sku),
    getCategories(),
    getStock(sku),
  ]);
  return { product, categories, stock };
}

/** ADMIN: change a product's details (also activate or deactivate it) and its stock. */
export default function AdminProductEditPage() {
  const { sku } = useParams(); // from the URL: /admin/products/:sku/edit
  const [isSaving, setIsSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);
  const [successMessage, setSuccessMessage] = useState('');
  const { data, isLoading, error, reload } = useApiData(() => loadProductPage(sku), [sku]);

  async function handleSubmit(values) {
    setIsSaving(true);
    setSaveError(null);
    setSuccessMessage('');
    try {
      await updateProduct(sku, toUpdateProductRequest(values));
      setSuccessMessage('The product was saved.');
      reload(); // show the saved values, e.g. the new Active/Inactive status
    } catch (updateError) {
      setSaveError(updateError);
    } finally {
      setIsSaving(false);
    }
  }

  if (isLoading) {
    return <LoadingSpinner />;
  }
  if (error) {
    return <ErrorAlert error={error} />;
  }

  const { product, categories, stock } = data;

  return (
    <div className="space-y-6">
      <BackLink to="/admin/products">Back to the catalog</BackLink>

      <div className="flex items-center gap-4">
        <ProductImage categoryCode={product.categoryCode} size="sm" />
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="text-2xl font-bold tracking-tight text-slate-900 sm:text-3xl">
              {product.name}
            </h1>
            <StatusBadge status={product.active ? 'ACTIVE' : 'INACTIVE'} />
          </div>
          <p className="mt-1 text-sm text-slate-500">
            SKU {product.sku}
            {product.active && (
              <>
                {' '}
                &middot;{' '}
                <Link
                  to={`/products/${product.sku}`}
                  className="font-medium text-brand-600 hover:text-brand-800"
                >
                  View in the shop
                </Link>
              </>
            )}
          </p>
        </div>
      </div>

      {successMessage && <Alert type="success">{successMessage}</Alert>}

      <ProductForm
        initialValues={productToFormValues(product)}
        categories={categories}
        isNew={false}
        isSaving={isSaving}
        error={saveError}
        submitLabel="Save product"
        onSubmit={handleSubmit}
      />

      <StockForm sku={product.sku} initialStock={stock} />
    </div>
  );
}
