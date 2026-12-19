import Card from '../ui/Card.jsx';
import Icon from '../ui/Icon.jsx';

// The steps of a normal order, in order.
const STEPS = [
  { status: 'CONFIRMED', label: 'Confirmed' },
  { status: 'PROCESSING', label: 'Processing' },
  { status: 'SHIPPED', label: 'Shipped' },
  { status: 'DELIVERED', label: 'Delivered' },
];

/**
 * Shows how far an order has come: Confirmed, Processing, Shipped, Delivered.
 * Shows nothing for orders outside these steps, e.g. cancelled or refunded ones.
 */
export default function OrderProgress({ status }) {
  const currentIndex = STEPS.findIndex((step) => step.status === status);
  if (currentIndex === -1) {
    return null;
  }

  return (
    <Card>
      <ol className="flex">
        {STEPS.map((step, index) => {
          const isDone = index <= currentIndex;
          const isFirst = index === 0;
          const isLast = index === STEPS.length - 1;
          return (
            <li key={step.status} className="flex flex-1 flex-col items-center gap-2 text-center">
              <div className="flex w-full items-center">
                {/* The line to the previous step, and the line to the next step */}
                <span className={`h-0.5 flex-1 ${lineClasses(!isFirst, index <= currentIndex)}`} />
                <span
                  className={`flex size-9 items-center justify-center rounded-full text-sm font-semibold ${
                    isDone
                      ? 'bg-brand-600 text-white shadow-sm'
                      : 'border-2 border-slate-200 bg-white text-slate-400'
                  }`}
                >
                  {isDone ? <Icon name="check" className="size-5" /> : index + 1}
                </span>
                <span className={`h-0.5 flex-1 ${lineClasses(!isLast, index < currentIndex)}`} />
              </div>
              <span
                className={`text-xs font-medium sm:text-sm ${isDone ? 'text-slate-900' : 'text-slate-400'}`}
              >
                {step.label}
              </span>
            </li>
          );
        })}
      </ol>
    </Card>
  );
}

/** A line that does not exist (before the first or after the last step) is invisible. */
function lineClasses(exists, isDone) {
  if (!exists) {
    return 'invisible';
  }
  return isDone ? 'bg-brand-600' : 'bg-slate-200';
}
