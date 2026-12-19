import { useState } from 'react';
import { BUDGET_LIMITS } from '../../utils/budgetForm.js';
import { formatMoney, formatNumber } from '../../utils/formatters.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import Checkbox from '../ui/Checkbox.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Input from '../ui/Input.jsx';
import Select from '../ui/Select.jsx';

/**
 * The AI assistant settings of one customer. An empty limit uses the default.
 * It only keeps the typed values; the page decides what to do with them in `onSubmit(values)`.
 *
 * @param {object} props
 * @param {object} props.initialValues starting values (see utils/budgetForm.js)
 * @param {object} props.defaults the default limits (budget.defaults), shown next to each label
 * @param {string} props.currency the currency of the cost limit, e.g. USD
 */
export default function AiBudgetForm({
  initialValues,
  defaults,
  currency,
  isSaving,
  error,
  onSubmit,
}) {
  const [values, setValues] = useState(initialValues);

  // One handler for every field: the field's `name` says which value to change.
  function handleChange(event) {
    const { name, type, value, checked } = event.target;
    setValues((current) => ({ ...current, [name]: type === 'checkbox' ? checked : value }));
  }

  // Empties every limit, so all defaults apply after saving. Status and budget stay as they are.
  function clearLimits() {
    setValues((current) => {
      const cleared = { ...current };
      BUDGET_LIMITS.forEach(({ field }) => {
        cleared[field] = '';
      });
      return cleared;
    });
  }

  function handleSubmit(event) {
    event.preventDefault();
    onSubmit(values);
  }

  return (
    <Card>
      <form onSubmit={handleSubmit} className="space-y-5">
        <h2 className="text-lg font-semibold text-slate-900">Settings</h2>

        <Select
          id="status"
          name="status"
          label="AI assistant"
          value={values.status}
          onChange={handleChange}
          className="max-w-md"
        >
          <option value="ACTIVE">Active: the customer can chat with the assistant</option>
          <option value="SUSPENDED">Suspended: the customer cannot chat with the assistant</option>
        </Select>

        <Checkbox
          id="budgetEnabled"
          name="budgetEnabled"
          label="Check the daily and monthly limits (messages, tokens and cost)"
          checked={values.budgetEnabled}
          onChange={handleChange}
        />
        <p className="-mt-3 text-xs text-slate-500">
          Messages per minute and per hour are always checked, even when this box is not ticked.
        </p>

        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-2">
          {BUDGET_LIMITS.map((limit) => (
            <Input
              key={limit.field}
              id={limit.field}
              name={limit.field}
              label={
                limit.isMoney
                  ? `${limit.label} (default ${formatMoney(defaults[limit.field], currency)})`
                  : `${limit.label} (default ${formatNumber(defaults[limit.field])})`
              }
              type="number"
              min={limit.isMoney ? '0' : '1'}
              step={limit.isMoney ? '0.01' : '1'}
              placeholder="Default"
              value={values[limit.field]}
              onChange={handleChange}
            />
          ))}
        </div>

        <ErrorAlert error={error} />

        <div className="flex flex-wrap gap-2">
          <Button type="submit" disabled={isSaving}>
            {isSaving ? 'Saving...' : 'Save settings'}
          </Button>
          <Button variant="secondary" onClick={clearLimits} disabled={isSaving}>
            Use the default limits
          </Button>
        </div>
      </form>
    </Card>
  );
}
