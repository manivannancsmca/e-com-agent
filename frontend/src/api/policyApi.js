// Policy service: search the company policies (returns, refunds, shipping...).
import { httpClient } from './httpClient.js';

/**
 * Finds the policy text that answers a question.
 * Returns { noRelevantPolicyFound, results: [{ rank, content, source: { title, version, section, page } }],
 *           notice }.
 */
export function searchPolicies(query) {
  return httpClient.post('/policies/search', { query });
}
