import ButtonLink from '../components/ui/ButtonLink.jsx';

/** Shown for any address that is not in the list of routes in App.jsx. */
export default function NotFoundPage() {
  return (
    <div className="py-20 text-center">
      <p className="text-6xl font-extrabold tracking-tight text-brand-600">404</p>
      <h1 className="mt-4 text-3xl font-bold tracking-tight text-slate-900">Page not found</h1>
      <p className="mt-3 text-slate-600">Sorry, we could not find the page you are looking for.</p>
      <ButtonLink to="/products" className="mt-8">
        Go to the products
      </ButtonLink>
    </div>
  );
}
