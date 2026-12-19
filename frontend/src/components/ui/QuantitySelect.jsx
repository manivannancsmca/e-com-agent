import Select from './Select.jsx';

/**
 * A dropdown with the numbers 1 to `max`. `onChange` receives the chosen number.
 * Example: <QuantitySelect id="quantity" max={10} value={quantity} onChange={setQuantity} />
 */
export default function QuantitySelect({
  id,
  label = 'Quantity',
  hideLabel,
  max,
  value,
  onChange,
  className,
}) {
  const numbers = Array.from({ length: max }, (_, index) => index + 1); // [1, 2, ..., max]

  return (
    <Select
      id={id}
      label={label}
      hideLabel={hideLabel}
      value={value}
      onChange={(event) => onChange(Number(event.target.value))}
      className={className}
    >
      {numbers.map((number) => (
        <option key={number} value={number}>
          {number}
        </option>
      ))}
    </Select>
  );
}
