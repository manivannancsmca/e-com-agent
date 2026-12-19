import { config } from '../config.js';
import Card from './ui/Card.jsx';
import Icon from './ui/Icon.jsx';

// What a customer can do with an account, shown next to the sign-in and register forms.
const FEATURES = [
  { icon: 'truck', text: 'Follow your orders from payment to delivery' },
  { icon: 'refresh', text: 'Ask for a refund online, no phone call needed' },
  { icon: 'sparkles', text: 'Get quick answers from our AI assistant' },
];

/**
 * The frame of the sign-in and register pages: a colored panel on the left (big screens only)
 * and the form on the right.
 * Example: <AuthCard title="Welcome back" subtitle="Sign in to continue.">...form...</AuthCard>
 */
export default function AuthCard({ title, subtitle, children }) {
  return (
    <Card padded={false} className="mx-auto grid max-w-5xl overflow-hidden lg:grid-cols-2">
      <div className="hidden flex-col justify-between gap-10 bg-linear-to-br from-brand-600 via-brand-700 to-violet-700 p-10 text-white lg:flex">
        <div className="flex items-center gap-2.5 text-lg font-bold">
          {/* The white tile makes the logo stand out: it has the same colors as this panel. */}
          <span className="flex size-11 items-center justify-center rounded-xl bg-white shadow-sm">
            <img src="/favicon.svg" alt="" className="size-7" />
          </span>
          {config.appName}
        </div>

        <div>
          <h2 className="text-3xl leading-tight font-bold">
            Everything you ordered, in one place.
          </h2>
          <ul className="mt-8 space-y-4">
            {FEATURES.map((feature) => (
              <li key={feature.text} className="flex items-center gap-3 text-brand-50">
                <span className="flex size-9 items-center justify-center rounded-lg bg-white/10">
                  <Icon name={feature.icon} className="size-5" />
                </span>
                {feature.text}
              </li>
            ))}
          </ul>
        </div>
      </div>

      <div className="p-8 sm:p-12">
        <h1 className="text-2xl font-bold tracking-tight text-slate-900">{title}</h1>
        <p className="mt-1.5 text-sm text-slate-500">{subtitle}</p>
        <div className="mt-8">{children}</div>
      </div>
    </Card>
  );
}
