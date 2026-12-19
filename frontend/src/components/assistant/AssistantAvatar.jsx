import Icon from '../ui/Icon.jsx';

/** The assistant's round icon, shown next to its messages and while it is typing. */
export default function AssistantAvatar() {
  return (
    <span className="flex size-8 shrink-0 items-center justify-center rounded-full bg-linear-to-br from-brand-500 to-violet-600 text-white shadow-sm">
      <Icon name="sparkles" className="size-4" />
    </span>
  );
}
