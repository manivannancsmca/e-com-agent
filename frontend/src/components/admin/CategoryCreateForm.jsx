import { useState } from 'react';
import { createCategory } from '../../api/catalogApi.js';
import { CATEGORY_CODE_PATTERN } from '../../constants.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Input from '../ui/Input.jsx';

/** Form to add a category. `onCreated(message)` is called after it was created. */
export default function CategoryCreateForm({ onCreated }) {
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState(null);

  async function handleSubmit(event) {
    event.preventDefault();
    setIsSaving(true);
    setError(null);
    try {
      const category = await createCategory({
        code: code.trim().toLowerCase(),
        name: name.trim(),
        description: description.trim(),
      });
      // Empty the form for the next category.
      setCode('');
      setName('');
      setDescription('');
      onCreated(`The category "${category.name}" was created.`);
    } catch (createError) {
      setError(createError); // e.g. the code already exists
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <Card>
      <h2 className="mb-4 text-lg font-semibold text-slate-900">New category</h2>
      <form onSubmit={handleSubmit} className="flex flex-wrap items-end gap-4">
        <Input
          id="new-category-code"
          label="Code (cannot be changed later)"
          placeholder="e.g. garden-tools"
          pattern={CATEGORY_CODE_PATTERN}
          title="2 to 50 lower-case letters, digits or dashes"
          value={code}
          onChange={(event) => setCode(event.target.value)}
          required
          className="w-56"
        />
        <Input
          id="new-category-name"
          label="Name"
          placeholder="e.g. Garden Tools"
          maxLength={100}
          value={name}
          onChange={(event) => setName(event.target.value)}
          required
          className="w-56"
        />
        <Input
          id="new-category-description"
          label="Description (optional)"
          maxLength={500}
          value={description}
          onChange={(event) => setDescription(event.target.value)}
          className="min-w-56 flex-1"
        />
        <Button type="submit" disabled={isSaving}>
          {isSaving ? 'Creating...' : 'Create category'}
        </Button>
      </form>
      <ErrorAlert error={error} className="mt-4" />
    </Card>
  );
}
