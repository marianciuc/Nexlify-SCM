import { createFileRoute } from '@tanstack/react-router';

import { NOTIFICATION_FILTERS, NotificationCenter, type NotificationFilter } from '@/features/shell/account/NotificationCenter';

type NotificationsSearch = { filter?: NotificationFilter };

/** SCR-014 Centrum powiadomień (ALL). The filter lives in the URL (`?filter=`). */
export const Route = createFileRoute('/notifications/')({
  validateSearch: (search: Record<string, unknown>): NotificationsSearch =>
    NOTIFICATION_FILTERS.includes(search.filter as NotificationFilter) ? { filter: search.filter as NotificationFilter } : {},
  component: NotificationsPage,
});

function NotificationsPage() {
  const { filter = 'unread' } = Route.useSearch();
  const navigate = Route.useNavigate();
  return <NotificationCenter filter={filter} onFilterChange={(next) => void navigate({ search: { filter: next }, replace: true })} />;
}
