import { useEffect, useState } from 'react';

/**
 * Loads data from the backend when a page opens, and again whenever one of the `dependencies` changes.
 *
 * Example:
 *   const { data: order, isLoading, error, reload } = useApiData(
 *     () => getOrder(orderNumber),
 *     [orderNumber],
 *   );
 *
 * @param {() => Promise<any>} loadData calls one of the functions in src/api
 * @param {Array} dependencies the values `loadData` uses; when one changes, the data is loaded again
 *   (the linter checks this list for you, like it does for useEffect)
 * @returns {{ data: any, isLoading: boolean, error: Error | null, reload: () => void }}
 *   `data` is null until the first answer arrives. Call `reload()` to load again, e.g. after a change.
 */
export function useApiData(loadData, dependencies) {
  const [data, setData] = useState(null);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState(null);
  const [reloadCount, setReloadCount] = useState(0);

  useEffect(
    () => {
      // When the dependencies change before the answer arrives, the old answer must be ignored,
      // otherwise it could overwrite the newer one. React calls the cleanup function below first.
      let isCancelled = false;

      async function load() {
        setIsLoading(true);
        setError(null);
        try {
          const result = await loadData();
          if (!isCancelled) {
            setData(result);
          }
        } catch (loadError) {
          if (!isCancelled) {
            setError(loadError);
          }
        } finally {
          if (!isCancelled) {
            setIsLoading(false);
          }
        }
      }

      load();

      return () => {
        isCancelled = true;
      };
    },
    // The callers' dependencies are checked by the linter where useApiData is called (see .oxlintrc.json).
    // oxlint-disable-next-line react/exhaustive-deps
    [...dependencies, reloadCount],
  );

  function reload() {
    setReloadCount((count) => count + 1);
  }

  return { data, isLoading, error, reload };
}
