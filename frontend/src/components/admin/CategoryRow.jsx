import { useState } from 'react';
import { deleteCategory, updateCategory } from '../../api/catalogApi.js';
import Button from '../ui/Button.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Input from '../ui/Input.jsx';
import { cellClasses, rowClasses } from '../ui/tableStyles.js';

/**
 * One category in the categories table, with "Edit" (name and description) and "Delete".
 * `onChanged(message)` is called after a successful change.
 */
export default function CategoryRow({ category, onChanged }) {
  const [isEditing, setIsEditing] = useState(false);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState(null);

  function startEditing() {
    setName(category.name);
    setDescription(category.description || '');
    setError(null);
    setIsEditing(true);
  }

  async function handleSave() {
    if (!name.trim()) {
      setError(new Error('Please enter a name.'));
      return;
    }
    setIsSaving(true);
    setError(null);
    try {
      await updateCategory(category.code, { name: name.trim(), description: description.trim() });
      setIsEditing(false);
      onChanged(`The category "${name.trim()}" was saved.`);
    } catch (saveError) {
      setError(saveError);
    } finally {
      setIsSaving(false);
    }
  }

  async function handleDelete() {
    if (!window.confirm(`Delete the category "${category.name}"?`)) {
      return;
    }
    setIsSaving(true);
    setError(null);
    try {
      await deleteCategory(category.code);
      onChanged(`The category "${category.name}" was deleted.`);
    } catch (deleteError) {
      setError(deleteError); // e.g. the category still has products
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <>
      <tr className={rowClasses}>
        <td className={cellClasses}>
          <code className="rounded-md bg-slate-100 px-2 py-0.5 text-xs text-slate-700">
            {category.code}
          </code>
        </td>
        {isEditing ? (
          <>
            <td className={cellClasses}>
              <Input
                id={`category-name-${category.code}`}
                label={`Name of ${category.code}`}
                hideLabel
                maxLength={100}
                value={name}
                onChange={(event) => setName(event.target.value)}
              />
            </td>
            <td className={cellClasses}>
              <Input
                id={`category-description-${category.code}`}
                label={`Description of ${category.code}`}
                hideLabel
                maxLength={500}
                value={description}
                onChange={(event) => setDescription(event.target.value)}
              />
            </td>
          </>
        ) : (
          <>
            <td className={`${cellClasses} font-medium text-slate-900`}>{category.name}</td>
            <td className={`${cellClasses} min-w-48 whitespace-normal text-slate-600`}>
              {category.description || '-'}
            </td>
          </>
        )}
        <td className={cellClasses}>
          <div className="flex justify-end gap-2">
            {isEditing ? (
              <>
                <Button size="sm" onClick={handleSave} disabled={isSaving}>
                  Save
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => setIsEditing(false)}
                  disabled={isSaving}
                >
                  Cancel
                </Button>
              </>
            ) : (
              <>
                <Button variant="secondary" size="sm" onClick={startEditing} disabled={isSaving}>
                  Edit
                </Button>
                <Button variant="danger" size="sm" onClick={handleDelete} disabled={isSaving}>
                  Delete
                </Button>
              </>
            )}
          </div>
        </td>
      </tr>

      {error && (
        <tr>
          <td colSpan={4} className="px-6 pb-4">
            <ErrorAlert error={error} />
          </td>
        </tr>
      )}
    </>
  );
}
