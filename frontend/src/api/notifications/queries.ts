import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import useAuthStore from '@/service/auth/auth-store';

import { notificationsFixtures } from './fixtures';
import type { AppNotification } from './types';

// TODO(api): verify paths against the notification service (note 12 §3) when the notification centre is built.

/** Notification history (REST); live updates arrive over STOMP and invalidate this query. */
export function useNotificationsQuery() {
    const userId = useAuthStore((state) => state.userData?.id);
    return useQuery<AppNotification[]>({
        queryKey: queryKeys.notifications.all(userId),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => notificationsFixtures.all());
            return pageContent(await http<{ content?: AppNotification[] } | AppNotification[]>('/api/v1/notifications'));
        },
        staleTime: 30 * 1000,
    });
}

export function useMarkNotificationReadMutation() {
    const queryClient = useQueryClient();
    const userId = useAuthStore((state) => state.userData?.id);

    return useMutation({
        mutationFn: async (id: string) => {
            if (!fixturesEnabled()) return http(`/api/v1/notifications/${encodeURIComponent(id)}/read`, { method: 'POST' });
            return fixtureResponse(() => notificationsFixtures.update((n) => n.id === id, (n) => ({ ...n, read: true })));
        },
        onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.notifications.all(userId) }),
    });
}
