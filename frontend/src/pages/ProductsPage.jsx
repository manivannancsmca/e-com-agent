import { useState } from 'react';
import { getCategories, getProducts } from '../api/catalogApi.js';
import ProductCard from '../components/products/ProductCard.jsx';
import Button from '../components/ui/Button.jsx';
import EmptyState from '../components/ui/EmptyState.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import FilterChips from '../components/ui/FilterChips.jsx';
import Input from '../components/ui/Input.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import Pagination from '../components/ui/Pagination.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { formatCount } from '../utils/formatters.js';

export default function ProductsPage() {
  const [searchText, setSearchText] = useState(''); // what is typed in the search box
  const [search, setSearch] = useState(''); // what we search for (updated when the form is sent)
  const [categoryCode, setCategoryCode] = useState('');
  const [page, setPage] = useState(0);

  const { data: categories } = useApiData(() => getCategories(), []);
  const {
    data: productPage,
    isLoading,
    error,
  } = useApiData(() => getProducts({ search, categoryCode, page }), [search, categoryCode, page]);

  function handleSearch(event) {
    event.preventDefault();
    setSearch(searchText.trim());
    setPage(0); // a new search starts at the first page
  }

  function handleCategoryChange(newCategoryCode) {
    setCategoryCode(newCategoryCode);
    setPage(0);
  }

  function clearFilters() {
    setSearchText('');
    setSearch('');
    setCategoryCode('');
    setPage(0);
  }

  const products = productPage?.content || [];
  // "All" first, then one chip per category.
  const categoryOptions = [
    { value: '', label: 'All' },
    ...(categories || []).map((category) => ({ value: category.code, label: category.name })),
  ];

  return (
    <div className="space-y-8">
      {/* The banner with the search box */}
      <section className="rounded-3xl bg-linear-to-br from-brand-600 via-brand-700 to-violet-700 px-6 py-10 text-white shadow-lg sm:px-10 sm:py-14">
        <div className="max-w-2xl">
          <h1 className="text-3xl font-bold tracking-tight sm:text-4xl">
            Find something you&apos;ll love
          </h1>
          <p className="mt-3 text-brand-100">Search the catalog, or pick a category below.</p>
          <form onSubmit={handleSearch} className="mt-8 flex flex-col gap-3 sm:flex-row">
            <Input
              id="search"
              label="Search products"
              hideLabel
              icon="search"
              type="search"
              placeholder="Search products, e.g. laptop"
              value={searchText}
              onChange={(event) => setSearchText(event.target.value)}
              className="flex-1"
            />
            <Button type="submit" variant="secondary">
              Search
            </Button>
          </form>
        </div>
      </section>

      <FilterChips
        label="Category"
        options={categoryOptions}
        value={categoryCode}
        onChange={handleCategoryChange}
      />

      <ErrorAlert error={error} />
      {isLoading && <LoadingSpinner message="Loading products..." />}

      {!isLoading && !error && products.length === 0 && (
        <EmptyState
          icon="search"
          title="No products found"
          text="Try other words, or look in all categories."
          action={
            <Button variant="secondary" onClick={clearFilters}>
              Show all products
            </Button>
          }
        />
      )}

      {!isLoading && products.length > 0 && (
        <>
          <p className="text-sm text-slate-500">
            {formatCount(productPage.totalElements, 'product')}
            {search && ` for "${search}"`}
          </p>
          <div className="grid gap-6 sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-4">
            {products.map((product) => (
              <ProductCard key={product.sku} product={product} />
            ))}
          </div>
        </>
      )}

      <Pagination page={page} totalPages={productPage?.totalPages || 0} onPageChange={setPage} />
    </div>
  );
}
