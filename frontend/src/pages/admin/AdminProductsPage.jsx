import { useState } from 'react';
import { useLocation } from 'react-router';
import { deactivateProduct, getProducts } from '../../api/catalogApi.js';
import CatalogTabs from '../../components/admin/CatalogTabs.jsx';
import ProductImage from '../../components/products/ProductImage.jsx';
import Alert from '../../components/ui/Alert.jsx';
import Button from '../../components/ui/Button.jsx';
import ButtonLink from '../../components/ui/ButtonLink.jsx';
import Card from '../../components/ui/Card.jsx';
import EmptyState from '../../components/ui/EmptyState.jsx';
import ErrorAlert from '../../components/ui/ErrorAlert.jsx';
import Icon from '../../components/ui/Icon.jsx';
import Input from '../../components/ui/Input.jsx';
import LoadingSpinner from '../../components/ui/LoadingSpinner.jsx';
import PageHeader from '../../components/ui/PageHeader.jsx';
import Pagination from '../../components/ui/Pagination.jsx';
import StatusBadge from '../../components/ui/StatusBadge.jsx';
import {
  cellClasses,
  headerCellClasses,
  rowClasses,
  tableClasses,
  tableHeadClasses,
} from '../../components/ui/tableStyles.js';
import { useApiData } from '../../hooks/useApiData.js';
import { formatMoney } from '../../utils/formatters.js';

/** ADMIN: all products, active and inactive, with links to create, edit and deactivate them. */
export default function AdminProductsPage() {
  const location = useLocation();
  const [searchText, setSearchText] = useState('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  // The "new product" page sends a message here after creating a product.
  const [successMessage, setSuccessMessage] = useState(location.state?.successMessage || '');
  const [deactivatingSku, setDeactivatingSku] = useState(null);
  const [actionError, setActionError] = useState(null);
  const {
    data: productPage,
    isLoading,
    error,
    reload,
  } = useApiData(
    () => getProducts({ search, includeInactive: true, page, size: 20 }),
    [search, page],
  );

  const products = productPage?.content || [];

  function handleSearch(event) {
    event.preventDefault();
    setSearch(searchText.trim());
    setPage(0);
  }

  async function handleDeactivate(product) {
    const question = `Deactivate "${product.name}"? Customers will no longer see it. You can activate it again later.`;
    if (!window.confirm(question)) {
      return;
    }
    setDeactivatingSku(product.sku);
    setActionError(null);
    try {
      await deactivateProduct(product.sku);
      setSuccessMessage(
        `"${product.name}" was deactivated. To sell it again, open it with Edit and tick "Active".`,
      );
      reload();
    } catch (deactivateError) {
      setActionError(deactivateError);
    } finally {
      setDeactivatingSku(null);
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Catalog"
        description="Products and categories of the shop."
        actions={
          <ButtonLink to="/admin/products/new">
            <Icon name="plus" className="size-4" />
            New product
          </ButtonLink>
        }
      />
      <CatalogTabs />

      <form onSubmit={handleSearch} className="flex flex-wrap items-end gap-3">
        <Input
          id="search"
          label="Search products"
          hideLabel
          icon="search"
          type="search"
          placeholder="Search by product name"
          value={searchText}
          onChange={(event) => setSearchText(event.target.value)}
          className="max-w-md min-w-48 flex-1"
        />
        <Button type="submit" variant="secondary">
          Search
        </Button>
      </form>

      {successMessage && <Alert type="success">{successMessage}</Alert>}
      <ErrorAlert error={error || actionError} />
      {isLoading && <LoadingSpinner message="Loading products..." />}

      {!isLoading && !error && products.length === 0 && (
        <EmptyState icon="search" title="No products found" text="Try another name." />
      )}

      {!isLoading && products.length > 0 && (
        <Card padded={false} className="overflow-x-auto">
          <table className={tableClasses}>
            <thead className={tableHeadClasses}>
              <tr>
                <th className={headerCellClasses}>Product</th>
                <th className={headerCellClasses}>Category</th>
                <th className={`${headerCellClasses} text-right`}>Price</th>
                <th className={`${headerCellClasses} text-right`}>Available</th>
                <th className={headerCellClasses}>Status</th>
                <th className={headerCellClasses}>
                  <span className="sr-only">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {products.map((product) => (
                <tr key={product.sku} className={rowClasses}>
                  <td className={cellClasses}>
                    <div className="flex items-center gap-3">
                      <ProductImage categoryCode={product.categoryCode} size="xs" />
                      <div className="min-w-0">
                        <p className="font-medium text-slate-900">{product.name}</p>
                        <p className="text-xs text-slate-500">{product.sku}</p>
                      </div>
                    </div>
                  </td>
                  <td className={`${cellClasses} text-slate-600`}>{product.categoryCode}</td>
                  <td className={`${cellClasses} text-right font-medium`}>
                    {formatMoney(product.price, product.currency)}
                  </td>
                  <td className={`${cellClasses} text-right text-slate-600`}>
                    {product.availableQuantity}
                  </td>
                  <td className={cellClasses}>
                    <StatusBadge status={product.active ? 'ACTIVE' : 'INACTIVE'} />
                  </td>
                  <td className={cellClasses}>
                    <div className="flex justify-end gap-2">
                      <ButtonLink
                        to={`/admin/products/${product.sku}/edit`}
                        variant="secondary"
                        size="sm"
                      >
                        Edit
                      </ButtonLink>
                      {product.active && (
                        <Button
                          variant="danger"
                          size="sm"
                          onClick={() => handleDeactivate(product)}
                          disabled={deactivatingSku !== null}
                        >
                          {deactivatingSku === product.sku ? 'Deactivating...' : 'Deactivate'}
                        </Button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      )}

      <Pagination page={page} totalPages={productPage?.totalPages || 0} onPageChange={setPage} />
    </div>
  );
}
