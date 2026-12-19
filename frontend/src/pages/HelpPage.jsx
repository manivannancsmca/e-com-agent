import { useState } from 'react';
import { searchPolicies } from '../api/policyApi.js';
import Alert from '../components/ui/Alert.jsx';
import Button from '../components/ui/Button.jsx';
import Card from '../components/ui/Card.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Icon from '../components/ui/Icon.jsx';
import Input from '../components/ui/Input.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';

// Questions to start with. Clicking one puts it in the search box.
const EXAMPLE_QUESTIONS = [
  'How long do I have to return an item?',
  'When is a refund paid back?',
  'What is the return policy for electronics?',
];

/** Search the company policies (returns, refunds, shipping...) with a question in plain words. */
export default function HelpPage() {
  const [query, setQuery] = useState('');
  const [searchResult, setSearchResult] = useState(null);
  const [isSearching, setIsSearching] = useState(false);
  const [error, setError] = useState(null);

  async function handleSearch(event) {
    event.preventDefault();
    setIsSearching(true);
    setError(null);
    try {
      const result = await searchPolicies(query.trim());
      setSearchResult(result);
    } catch (searchError) {
      setError(searchError);
    } finally {
      setIsSearching(false);
    }
  }

  return (
    <div className="space-y-8">
      <div className="text-center">
        <div className="mx-auto flex size-12 items-center justify-center rounded-2xl bg-brand-50 text-brand-600">
          <Icon name="question" className="size-6" />
        </div>
        <h1 className="mt-4 text-3xl font-bold tracking-tight text-slate-900">How can we help?</h1>
        <p className="mt-2 text-slate-600">
          Ask a question about our policies, such as returns, refunds or shipping.
        </p>
      </div>

      {/* The search box stays narrower than the page: a short question needs no wide field. */}
      <div className="mx-auto max-w-3xl space-y-3">
        <form onSubmit={handleSearch} className="flex flex-col gap-3 sm:flex-row">
          <Input
            id="policy-question"
            label="Your question"
            hideLabel
            icon="search"
            placeholder="e.g. What is the return policy for electronics?"
            maxLength={500}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            required
            className="flex-1"
          />
          <Button type="submit" disabled={isSearching}>
            {isSearching ? 'Searching...' : 'Search'}
          </Button>
        </form>
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <span className="text-slate-500">Try:</span>
          {EXAMPLE_QUESTIONS.map((question) => (
            <button
              key={question}
              type="button"
              onClick={() => setQuery(question)}
              className="rounded-full bg-white px-3 py-1 text-slate-700 ring-1 ring-slate-200 transition ring-inset hover:bg-slate-50 hover:text-brand-700"
            >
              {question}
            </button>
          ))}
        </div>
      </div>

      <ErrorAlert error={error} />
      {isSearching && <LoadingSpinner message="Searching the policies..." />}

      {searchResult && !isSearching && <SearchResults searchResult={searchResult} />}
    </div>
  );
}

function SearchResults({ searchResult }) {
  if (searchResult.noRelevantPolicyFound) {
    return (
      <Alert type="info">
        We could not find a policy that answers this question. Try other words, or ask the
        assistant.
      </Alert>
    );
  }

  return (
    <div className="space-y-4">
      {/* Wide screens: two results next to each other, so the lines of text stay short */}
      <div className="grid grid-cols-1 items-start gap-4 xl:grid-cols-2">
        {searchResult.results.map((result) => (
          <Card key={result.source.chunkId}>
            <div className="flex items-start gap-3">
              <span className="flex size-9 shrink-0 items-center justify-center rounded-lg bg-brand-50 text-brand-600">
                <Icon name="document" className="size-5" />
              </span>
              <div className="min-w-0">
                <h2 className="font-semibold text-slate-900">
                  {result.source.title}{' '}
                  <span className="ml-1 rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-600">
                    Version {result.source.version}
                  </span>
                </h2>
                {result.source.section && (
                  <p className="mt-0.5 text-sm text-slate-500">{result.source.section}</p>
                )}
              </div>
            </div>
            <p className="mt-4 leading-relaxed whitespace-pre-line text-slate-700">
              {result.content}
            </p>
          </Card>
        ))}
      </div>
      <p className="text-xs text-slate-500">{searchResult.notice}</p>
    </div>
  );
}
