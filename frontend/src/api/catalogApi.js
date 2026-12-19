// Inventory service: products, categories and stock.
// Anyone can read products and categories, also without signing in. Changes are for ADMIN only.
import { httpClient } from './httpClient.js';

function productPath(sku) {
  return `/inventory/products/${encodeURIComponent(sku)}`;
}

function categoryPath(code) {
  return `/inventory/categories/${encodeURIComponent(code)}`;
}

// ---- Products ----

/**
 * Products, one page at a time (`page` starts at 0). Only active products, unless
 * `includeInactive` is true, which only ADMIN may ask for (anyone else gets a 403 error).
 * Returns { content: [{ sku, name, categoryCode, price, currency, active, inStock, availableQuantity }],
 *           page, size, totalElements, totalPages }.
 */
export function getProducts({
  search,
  categoryCode,
  includeInactive = false,
  page = 0,
  size = 12,
} = {}) {
  return httpClient.get('/inventory/products', {
    params: { q: search, category: categoryCode, includeInactive, page, size },
  });
}

/** One product (active or not) with its description, specifications and availability. */
export function getProduct(sku) {
  return httpClient.get(productPath(sku));
}

/**
 * ADMIN. Creates a product. Build the body with toCreateProductRequest (utils/productForm.js):
 * { sku, name, description, categoryCode, price, currency, specifications, initialStock }.
 */
export function createProduct(request) {
  return httpClient.post('/inventory/products', request);
}

/**
 * ADMIN. Replaces a product's details. Build the body with toUpdateProductRequest:
 * { name, description, categoryCode, price, currency, specifications, active }.
 */
export function updateProduct(sku, request) {
  return httpClient.put(productPath(sku), request);
}

/** ADMIN. Hides the product from customers. It is kept for old orders and can be activated again. */
export function deactivateProduct(sku) {
  return httpClient.delete(productPath(sku));
}

// ---- Categories ----

/** Returns [{ code, name, description }], sorted by code. */
export function getCategories() {
  return httpClient.get('/inventory/categories');
}

/** ADMIN. `code` is permanent: lower-case letters, digits and dashes, e.g. "garden-tools". */
export function createCategory({ code, name, description }) {
  return httpClient.post('/inventory/categories', { code, name, description: description || null });
}

/** ADMIN. Changes the name and description; the code cannot change. */
export function updateCategory(code, { name, description }) {
  return httpClient.put(categoryPath(code), { name, description: description || null });
}

/** ADMIN. Only works for a category without products (also inactive ones). */
export function deleteCategory(code) {
  return httpClient.delete(categoryPath(code));
}

// ---- Stock ----

/** ADMIN or SUPERVISOR. Returns { sku, onHand, reserved, available, expectedRestockDate }. */
export function getStock(sku) {
  return httpClient.get(`/inventory/stock/${encodeURIComponent(sku)}`);
}

/**
 * ADMIN. Sets the counted stock, e.g. after a delivery. `onHand` cannot be lower than what is reserved.
 * Both values are replaced, so send the current restock date again to keep it (or null to clear it).
 */
export function updateStock(sku, { onHand, expectedRestockDate }) {
  return httpClient.put(`/inventory/stock/${encodeURIComponent(sku)}`, {
    onHand,
    expectedRestockDate: expectedRestockDate || null,
  });
}
