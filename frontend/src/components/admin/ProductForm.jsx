import { useState } from 'react';
import { CURRENCY_PATTERN, SKU_PATTERN } from '../../constants.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import Checkbox from '../ui/Checkbox.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Input from '../ui/Input.jsx';
import Select from '../ui/Select.jsx';
import TextArea from '../ui/TextArea.jsx';
import SpecificationsEditor from './SpecificationsEditor.jsx';

/**
 * The product details form, used by the "new product" and "edit product" pages.
 * It only keeps the typed values; the page decides what to do with them in `onSubmit(values)`.
 *
 * @param {object} props
 * @param {object} props.initialValues starting values (see utils/productForm.js)
 * @param {Array} props.categories [{ code, name }] for the category dropdown
 * @param {boolean} props.isNew true: SKU and initial stock can be entered. false: "Active" can be changed
 */
export default function ProductForm({
  initialValues,
  categories,
  isNew,
  isSaving,
  error,
  submitLabel,
  onSubmit,
}) {
  const [values, setValues] = useState(initialValues);

  // One handler for every field: the field's `name` says which value to change.
  function handleChange(event) {
    const { name, type, value, checked } = event.target;
    setValues((current) => ({ ...current, [name]: type === 'checkbox' ? checked : value }));
  }

  function handleSpecificationsChange(specifications) {
    setValues((current) => ({ ...current, specifications }));
  }

  function handleSubmit(event) {
    event.preventDefault();
    onSubmit(values);
  }

  return (
    <Card>
      <form onSubmit={handleSubmit} className="divide-y divide-slate-100">
        <FormSection title="Basic information">
          {isNew && (
            <Input
              id="sku"
              name="sku"
              label="SKU (cannot be changed later)"
              placeholder="e.g. SKU-LAMP-001"
              pattern={SKU_PATTERN}
              title="3 to 40 letters, digits or dashes"
              value={values.sku}
              onChange={handleChange}
              required
              className="max-w-sm"
            />
          )}
          <Input
            id="name"
            name="name"
            label="Name"
            maxLength={150}
            value={values.name}
            onChange={handleChange}
            required
          />
          <TextArea
            id="description"
            name="description"
            label="Description (optional)"
            rows={4}
            maxLength={2000}
            value={values.description}
            onChange={handleChange}
          />
        </FormSection>

        <FormSection title={isNew ? 'Category, price and stock' : 'Category and price'}>
          <div className="grid gap-4 sm:grid-cols-3">
            <Select
              id="categoryCode"
              name="categoryCode"
              label="Category"
              value={values.categoryCode}
              onChange={handleChange}
              required
            >
              <option value="">Choose a category</option>
              {categories.map((category) => (
                <option key={category.code} value={category.code}>
                  {category.name}
                </option>
              ))}
            </Select>
            <Input
              id="price"
              name="price"
              label="Price"
              type="number"
              min="0.01"
              step="0.01"
              value={values.price}
              onChange={handleChange}
              required
            />
            <Input
              id="currency"
              name="currency"
              label="Currency (ISO code)"
              pattern={CURRENCY_PATTERN}
              title="Three letters, e.g. USD"
              maxLength={3}
              value={values.currency}
              onChange={handleChange}
              required
            />
          </div>
          {isNew && (
            <Input
              id="initialStock"
              name="initialStock"
              label="Initial stock"
              type="number"
              min="0"
              step="1"
              value={values.initialStock}
              onChange={handleChange}
              className="max-w-xs"
            />
          )}
        </FormSection>

        {!isNew && (
          <FormSection title="Visibility">
            <Checkbox
              id="active"
              name="active"
              label="Active: customers can find and buy this product"
              checked={values.active}
              onChange={handleChange}
            />
          </FormSection>
        )}

        <FormSection title="Specifications">
          <SpecificationsEditor
            specifications={values.specifications}
            onChange={handleSpecificationsChange}
          />
        </FormSection>

        {/* Wide screens: col-start-2 puts the button below the fields, not below the titles */}
        <div className="grid gap-4 pt-6 xl:grid-cols-4">
          <div className="space-y-4 xl:col-span-3 xl:col-start-2">
            <ErrorAlert error={error} />
            <Button type="submit" disabled={isSaving}>
              {isSaving ? 'Saving...' : submitLabel}
            </Button>
          </div>
        </div>
      </form>
    </Card>
  );
}

/**
 * A titled part of the form. The parts are separated by thin lines.
 * Wide screens: the title on the left and the fields on the right.
 */
function FormSection({ title, children }) {
  return (
    <section className="grid grid-cols-1 gap-4 py-6 first:pt-0 xl:grid-cols-4">
      <h2 className="text-sm font-semibold tracking-wide text-slate-900 uppercase">{title}</h2>
      <div className="space-y-4 xl:col-span-3">{children}</div>
    </section>
  );
}
