import type { AppNotification as LiveNotification } from '@/service/websocket/notification-store';

/** Notification (REST history + STOMP live). `source` is the section label ("Zakupy", "Faktury"), `href` the entity. */
export interface AppNotification extends LiveNotification {
    source?: string;
    href?: string;
}

/** Figma NotificationItem `Category` (22:3500): icon and tone. */
export type NotificationTone = 'order' | 'payment' | 'risk';

export function notificationTone(type: AppNotification['type']): NotificationTone {
    if (type === 'PAYMENT') return 'payment';
    if (type === 'ALERT') return 'risk';
    return 'order';
}
