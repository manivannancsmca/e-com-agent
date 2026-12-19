import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { createProduct, getCategories } from '../../api/catalogApi.js';
import ProductForm from '../../components/admin/ProductForm.jsx';
import Alert from '../../components/ui/Alert.jsx';
import BackLink from '../../components/ui/BackLink.jsx';
import ErrorAlert from '../../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../../components/ui/LoadingSpinner.jsx';
import PageHeader from '../../components/ui/PageHeader.jsx';
import { useApiData } from '../../hooks/useApiData.js';
import { EMPTY_PRODUCT_FORM, toCreateProductRequest } from '../../utils/productForm.js';

/** ADMIN: add a new product to the catalog. */
export default function AdminProductCreatePage() {
  const navigate = useNavigate();
  const [isSaving, setIsSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);
  const { data: categories, isLoading, error } = useApiData(() => getCategories(), []);

  async function handleSubmit(values) {
    setIsSaving(true);
    setSaveError(null);
    try {
      const product = await createProduct(toCreateProductRequest(values));
      navigate('/admin/products', {
        state: { successMessage: `"${product.name}" (${product.sku}) was added to the catalog.` },
      });
    } catch (createError) {
      setSaveError(createError); // e.g. the SKU already exists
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

  return (
    <div className="space-y-6">
      <BackLink to="/admin/products">Back to the catalog</BackLink>
      <PageHeader title="New product" description="Add a product to the shop." />

      {categories.length === 0 ? (
        <Alert type="info">
          Every product needs a category.{' '}
          <Link to="/admin/categories" className="font-semibold underline">
            Create a category first
          </Link>
          .
        </Alert>
      ) : (
        <ProductForm
          initialValues={EMPTY_PRODUCT_FORM}
          categories={categories}
          isNew
          isSaving={isSaving}
          error={saveError}
          submitLabel="Create product"
          onSubmit={handleSubmit}
        />
      )}
    </div>
  );
}
