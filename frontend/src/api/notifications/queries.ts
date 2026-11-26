import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as React from 'react';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import useAuthStore from '@/service/auth/auth-store';
import { useNotificationStore } from '@/service/websocket/notification-store';

import { notificationsFixtures } from './fixtures';
import type { AppNotification } from './types';

// Real API: notification service (note 12 §6) — GET returns the commons page envelope, read-state via POST.

/** Notification history (REST); live updates arrive over STOMP (see {@link useNotificationFeed}). */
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

export function useMarkAllNotificationsReadMutation() {
    const queryClient = useQueryClient();
    const userId = useAuthStore((state) => state.userData?.id);

    return useMutation({
        mutationFn: async () => {
            if (!fixturesEnabled()) return http('/api/v1/notifications/read-all', { method: 'POST' });
            return fixtureResponse(() => notificationsFixtures.set(notificationsFixtures.all().map((n) => ({ ...n, read: true }))));
        },
        onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.notifications.all(userId) }),
    });
}

/**
 * One feed for the bell (DRW-001) and the centre (SCR-014): live STOMP items first, then REST history.
 * Read state changes update the list on screen (no toast-only mutations).
 */
export function useNotificationFeed() {
    const query = useNotificationsQuery();
    const live = useNotificationStore((state) => state.notifications);
    const markLiveRead = useNotificationStore((state) => state.markAsRead);
    const markLiveAllRead = useNotificationStore((state) => state.markAllAsRead);
    const markRead = useMarkNotificationReadMutation();
    const markAll = useMarkAllNotificationsReadMutation();

    const items = React.useMemo<AppNotification[]>(() => {
        const history = query.data ?? [];
        const ids = new Set(history.map((n) => n.id));
        return [...live.filter((n) => !ids.has(n.id)), ...history];
    }, [live, query.data]);

    const unreadCount = items.filter((n) => !n.read).length;
    const liveIds = React.useMemo(() => new Set(live.map((n) => n.id)), [live]);

    const markAsRead = React.useCallback(
        (id: string) => {
            if (liveIds.has(id)) markLiveRead(id);
            else markRead.mutate(id);
        },
        [liveIds, markLiveRead, markRead],
    );

    const markAllAsRead = React.useCallback(async () => {
        markLiveAllRead();
        await markAll.mutateAsync();
    }, [markAll, markLiveAllRead]);

    return {
        items,
        unreadCount,
        isLoading: query.isLoading,
        error: query.error,
        refetch: query.refetch,
        markAsRead,
        markAllAsRead,
        markingAll: markAll.isPending,
    };
}
