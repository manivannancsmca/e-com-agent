// Converts between the product form and the inventory service.
// Form fields always hold text (exactly what was typed); the backend wants numbers and clean values.

/** The values of an empty "new product" form. */
export const EMPTY_PRODUCT_FORM = {
  sku: '',
  name: '',
  description: '',
  categoryCode: '',
  price: '',
  currency: 'USD',
  initialStock: '0',
  active: true,
  specifications: [], // [{ key, value, keySpec }]
};

/** The form values for an existing product (as returned by getProduct). */
export function productToFormValues(product) {
  return {
    ...EMPTY_PRODUCT_FORM,
    sku: product.sku,
    name: product.name,
    description: product.description || '',
    categoryCode: product.categoryCode,
    price: String(product.price),
    currency: product.currency,
    active: product.active,
    specifications: product.specifications.map((specification) => ({ ...specification })),
  };
}

/** The body for createProduct. */
export function toCreateProductRequest(values) {
  return {
    ...toSharedFields(values),
    sku: values.sku.trim().toUpperCase(),
    initialStock: Number(values.initialStock) || 0,
  };
}

/** The body for updateProduct. */
export function toUpdateProductRequest(values) {
  return {
    ...toSharedFields(values),
    active: values.active,
  };
}

/** The fields that creating and updating have in common. */
function toSharedFields(values) {
  return {
    name: values.name.trim(),
    description: values.description.trim() || null,
    categoryCode: values.categoryCode,
    price: Number(values.price),
    currency: values.currency.trim().toUpperCase(),
    specifications: values.specifications
      .map((specification) => ({
        key: specification.key.trim(),
        value: specification.value.trim(),
        keySpec: specification.keySpec,
      }))
      .filter((specification) => specification.key || specification.value), // skip empty rows
  };
}
