import { useState } from 'react';
import { Link } from 'react-router';
import { getNotifications, markNotificationRead } from '../api/notificationApi.js';
import Button from '../components/ui/Button.jsx';
import Card from '../components/ui/Card.jsx';
import EmptyState from '../components/ui/EmptyState.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Icon from '../components/ui/Icon.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { formatDateTime } from '../utils/formatters.js';

/**
 * The signed-in user's notifications, newest first. Customers see their own (refunds, replacement offers,
 * cancellations, replies from the support team). Supervisors and admins see the shared supervisor inbox
 * (refund approvals, escalations); an escalation links to its case on the Escalations page.
 */
export default function NotificationsPage() {
  const { data: inbox, isLoading, error, reload } = useApiData(() => getNotifications(), []);
  const [markError, setMarkError] = useState(null);

  async function handleMarkRead(id) {
    setMarkError(null);
    try {
      await markNotificationRead(id);
      reload();
    } catch (markReadError) {
      setMarkError(markReadError);
    }
  }

  const notifications = inbox?.notifications || [];

  return (
    <div className="space-y-6">
      <PageHeader
        title="Notifications"
        badge={
          inbox?.unreadCount > 0 && (
            <span className="rounded-full bg-brand-600 px-2.5 py-0.5 text-xs font-semibold text-white">
              {inbox.unreadCount} unread
            </span>
          )
        }
        description={
          inbox?.inbox === 'SUPERVISOR'
            ? 'Supervisor inbox, shared by all supervisors and admins.'
            : 'Updates about your orders, refunds and support cases.'
        }
      />

      <ErrorAlert error={error || markError} />
      {isLoading && <LoadingSpinner />}

      {!isLoading && !error && notifications.length === 0 && (
        <EmptyState
          icon="bell"
          title="No notifications yet"
          text="We will let you know here when something happens."
        />
      )}

      {notifications.length > 0 && (
        <Card padded={false}>
          <ul className="divide-y divide-slate-100">
            {notifications.map((notification) => {
              const isUnread = !notification.readAt;
              return (
                <li
                  key={notification.id}
                  className={`flex gap-4 p-5 sm:p-6 ${isUnread ? 'bg-brand-50/50' : ''}`}
                >
                  <span
                    className={`flex size-10 shrink-0 items-center justify-center rounded-full ${
                      isUnread ? 'bg-brand-100 text-brand-700' : 'bg-slate-100 text-slate-500'
                    }`}
                  >
                    <Icon name="bell" className="size-5" />
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div>
                        <p className="font-semibold text-slate-900">
                          {isUnread && (
                            <>
                              <span
                                className="mr-2 inline-block size-2 rounded-full bg-brand-600 align-middle"
                                aria-hidden="true"
                              />
                              <span className="sr-only">Unread: </span>
                            </>
                          )}
                          {notification.title}
                        </p>
                        <p className="mt-0.5 text-xs text-slate-500">
                          {formatDateTime(notification.createdAt)}
                          {notification.reference && ` · ${notification.reference}`}
                        </p>
                      </div>
                      {isUnread && (
                        <Button
                          variant="secondary"
                          size="sm"
                          onClick={() => handleMarkRead(notification.id)}
                        >
                          Mark as read
                        </Button>
                      )}
                    </div>
                    {/* whitespace-pre-line keeps the line breaks of longer messages, such as replacement offers */}
                    <p className="mt-2 max-w-3xl whitespace-pre-line text-slate-700">
                      {notification.body}
                    </p>
                    {notification.type === 'ESCALATION_REQUESTED' && notification.reference && (
                      <Link
                        to={`/escalations/${notification.reference}`}
                        className="mt-2 inline-block text-sm font-medium text-brand-600 hover:text-brand-800"
                      >
                        Open the case
                      </Link>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        </Card>
      )}
    </div>
  );
}
