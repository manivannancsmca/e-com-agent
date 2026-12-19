import Button from '../ui/Button.jsx';
import Checkbox from '../ui/Checkbox.jsx';
import Icon from '../ui/Icon.jsx';
import Input from '../ui/Input.jsx';

/**
 * Edits a product's list of specifications, e.g. "Weight: 1.2 kg".
 * `specifications` is [{ key, value, keySpec }]; `onChange` receives the whole new list.
 * A "key spec" is one of the most important facts about the product.
 */
export default function SpecificationsEditor({ specifications, onChange }) {
  function updateSpecification(index, field, value) {
    onChange(
      specifications.map((specification, position) =>
        position === index ? { ...specification, [field]: value } : specification,
      ),
    );
  }

  function addSpecification() {
    onChange([...specifications, { key: '', value: '', keySpec: false }]);
  }

  function removeSpecification(index) {
    onChange(specifications.filter((_, position) => position !== index));
  }

  return (
    <fieldset className="space-y-3">
      <legend className="sr-only">Specifications</legend>

      {specifications.length === 0 && (
        <p className="text-sm text-slate-500">No specifications yet.</p>
      )}

      {specifications.map((specification, index) => (
        // Every field here gets its value from the list, so the position is a safe key.
        <div
          key={index}
          className="flex flex-wrap items-center gap-3 rounded-xl bg-slate-50 p-3 ring-1 ring-slate-100"
        >
          <Input
            id={`specification-key-${index}`}
            label={`Specification ${index + 1} name`}
            hideLabel
            placeholder="Name, e.g. Weight"
            maxLength={60}
            value={specification.key}
            onChange={(event) => updateSpecification(index, 'key', event.target.value)}
            className="w-48"
          />
          <Input
            id={`specification-value-${index}`}
            label={`Specification ${index + 1} value`}
            hideLabel
            placeholder="Value, e.g. 1.2 kg"
            maxLength={200}
            value={specification.value}
            onChange={(event) => updateSpecification(index, 'value', event.target.value)}
            className="min-w-48 flex-1"
          />
          <Checkbox
            id={`specification-key-spec-${index}`}
            label="Key spec"
            checked={specification.keySpec}
            onChange={(event) => updateSpecification(index, 'keySpec', event.target.checked)}
          />
          <Button
            variant="ghost"
            onClick={() => removeSpecification(index)}
            aria-label={`Remove specification ${index + 1}`}
            title="Remove"
            className="px-2.5"
          >
            <Icon name="trash" className="size-5" />
          </Button>
        </div>
      ))}

      <Button variant="secondary" size="sm" onClick={addSpecification}>
        <Icon name="plus" className="size-4" />
        Add specification
      </Button>
    </fieldset>
  );
}
