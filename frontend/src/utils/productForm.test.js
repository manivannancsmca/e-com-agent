import { describe, expect, it } from 'vitest';
import {
  EMPTY_PRODUCT_FORM,
  productToFormValues,
  toCreateProductRequest,
  toUpdateProductRequest,
} from './productForm.js';

const filledForm = {
  ...EMPTY_PRODUCT_FORM,
  sku: ' sku-new-001 ',
  name: '  Desk Lamp ',
  description: '   ',
  categoryCode: 'home-kitchen',
  price: '24.50',
  currency: 'usd',
  initialStock: '7',
  specifications: [
    { key: ' Color ', value: ' Black ', keySpec: true },
    { key: '', value: '', keySpec: false }, // an empty row the admin added but did not fill in
  ],
};

describe('toCreateProductRequest', () => {
  it('cleans the typed values and turns numbers into numbers', () => {
    expect(toCreateProductRequest(filledForm)).toEqual({
      sku: 'SKU-NEW-001',
      name: 'Desk Lamp',
      description: null,
      categoryCode: 'home-kitchen',
      price: 24.5,
      currency: 'USD',
      initialStock: 7,
      specifications: [{ key: 'Color', value: 'Black', keySpec: true }],
    });
  });
});

describe('toUpdateProductRequest', () => {
  it('sends the active flag instead of the SKU and initial stock', () => {
    const request = toUpdateProductRequest({ ...filledForm, active: false });

    expect(request.active).toBe(false);
    expect(request).not.toHaveProperty('sku');
    expect(request).not.toHaveProperty('initialStock');
  });
});

describe('productToFormValues', () => {
  it('turns a product from the backend into form text', () => {
    const product = {
      sku: 'SKU-MOU-001',
      name: 'Glide Wireless Mouse',
      description: null,
      categoryCode: 'electronics',
      price: 39.99,
      currency: 'USD',
      active: true,
      specifications: [{ key: 'DPI', value: '1600', keySpec: false }],
    };

    const values = productToFormValues(product);

    expect(values.price).toBe('39.99');
    expect(values.description).toBe('');
    expect(values.specifications).toEqual(product.specifications);
    expect(values.specifications).not.toBe(product.specifications); // a copy, safe to edit
  });
});
