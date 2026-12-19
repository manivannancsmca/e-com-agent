import Alert from './Alert.jsx';

/**
 * Shows an error from an API call. Shows nothing when `error` is null, so you can always render it:
 *   <ErrorAlert error={error} />
 * Also lists invalid form fields, and the reference (correlation id) the support team needs.
 */
export default function ErrorAlert({ error, className = '' }) {
  if (!error) {
    return null;
  }

  const fieldErrors = error.fieldErrors || [];

  return (
    <Alert type="error" className={className}>
      <p>{error.message}</p>
      {fieldErrors.length > 0 && (
        <ul className="mt-2 list-disc pl-5">
          {fieldErrors.map((fieldError) => (
            <li key={fieldError.field}>
              {fieldError.field}: {fieldError.message}
            </li>
          ))}
        </ul>
      )}
      {error.correlationId && (
        <p className="mt-2 text-xs opacity-75">Reference: {error.correlationId}</p>
      )}
    </Alert>
  );
}
