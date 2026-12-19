import { useState } from 'react';
import { getCategories } from '../../api/catalogApi.js';
import CatalogTabs from '../../components/admin/CatalogTabs.jsx';
import CategoryCreateForm from '../../components/admin/CategoryCreateForm.jsx';
import CategoryRow from '../../components/admin/CategoryRow.jsx';
import Alert from '../../components/ui/Alert.jsx';
import ButtonLink from '../../components/ui/ButtonLink.jsx';
import Card from '../../components/ui/Card.jsx';
import ErrorAlert from '../../components/ui/ErrorAlert.jsx';
import Icon from '../../components/ui/Icon.jsx';
import LoadingSpinner from '../../components/ui/LoadingSpinner.jsx';
import PageHeader from '../../components/ui/PageHeader.jsx';
import {
  headerCellClasses,
  tableClasses,
  tableHeadClasses,
} from '../../components/ui/tableStyles.js';
import { useApiData } from '../../hooks/useApiData.js';

/** ADMIN: product categories. A category can only be deleted when no product uses it. */
export default function AdminCategoriesPage() {
  const [successMessage, setSuccessMessage] = useState('');
  const { data: categories, isLoading, error, reload } = useApiData(() => getCategories(), []);

  function handleCategoriesChanged(message) {
    setSuccessMessage(message);
    reload();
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

      {successMessage && <Alert type="success">{successMessage}</Alert>}

      <CategoryCreateForm onCreated={handleCategoriesChanged} />

      <ErrorAlert error={error} />
      {isLoading && <LoadingSpinner />}

      {!isLoading && categories && (
        <Card padded={false} className="overflow-x-auto">
          <table className={tableClasses}>
            <thead className={tableHeadClasses}>
              <tr>
                <th className={headerCellClasses}>Code</th>
                <th className={headerCellClasses}>Name</th>
                <th className={headerCellClasses}>Description</th>
                <th className={headerCellClasses}>
                  <span className="sr-only">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {categories.map((category) => (
                <CategoryRow
                  key={category.code}
                  category={category}
                  onChanged={handleCategoriesChanged}
                />
              ))}
            </tbody>
          </table>
        </Card>
      )}
    </div>
  );
}
