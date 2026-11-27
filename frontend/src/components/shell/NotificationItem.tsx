import { Boxes, CreditCard, Gavel, Package, ShieldAlert, Truck, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { notificationTone, type AppNotification, type NotificationTone } from '@/api/notifications';
import { formatRelative } from '@/lib/format';
import { cn } from '@/lib/utils';

const TONE: Record<NotificationTone, { circle: string }> = {
  order: { circle: 'bg-status-info-bg text-status-info-fg' },
  payment: { circle: 'bg-status-warning-bg text-status-warning-fg' },
  risk: { circle: 'bg-status-danger-bg text-status-danger-fg' },
};

/** Icon per AppNotification.type; the tone (colour, filter) stays the Figma Order/Payment/Risk category. */
const ICON: Record<AppNotification['type'], LucideIcon> = {
  ORDER: Package,
  STOCK: Boxes,
  LOGISTICS: Truck,
  PAYMENT: CreditCard,
  RFQ: Gavel,
  ALERT: ShieldAlert,
};

function relativeTime(timestamp: string): string {
  const parsed = Date.parse(timestamp);
  return Number.isNaN(parsed) ? timestamp : formatRelative(parsed);
}

export interface NotificationItemProps {
  notification: AppNotification;
  /** Click marks as read and opens the entity (Figma: "klik oznacza jako przeczytane i otwiera obiekt"). */
  onSelect?: (notification: AppNotification) => void;
  className?: string;
}

/** Figma NotificationItem (22:3500): State Unread/Read × Category Order/Payment/Risk. */
export function NotificationItem({ notification, onSelect, className }: NotificationItemProps) {
  const { t } = useTranslation();
  const tone = TONE[notificationTone(notification.type)];
  const Icon = ICON[notification.type] ?? Package;
  const unread = !notification.read;
  const meta = [relativeTime(notification.timestamp), notification.source].filter(Boolean).join(' · ');

  return (
    <button
      type='button'
      data-slot='notification-item'
      data-state={unread ? 'unread' : 'read'}
      onClick={() => onSelect?.(notification)}
      className={cn(
        'flex w-full items-start gap-3 px-4 py-3 text-left transition-colors outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset',
        unread ? 'bg-accent hover:bg-accent/70' : 'bg-background hover:bg-muted',
        className
      )}
    >
      <span
        aria-hidden
        data-type={notification.type}
        title={t(`shell.notifications.types.${notification.type}`)}
        className={cn('flex size-8 shrink-0 items-center justify-center rounded-full', tone.circle)}
      >
        <Icon className='size-4' />
      </span>
      <span className='flex min-w-0 flex-1 flex-col gap-0.5'>
        <span className='sr-only'>{t(`shell.notifications.types.${notification.type}`)}: </span>
        <span className={cn('text-foreground', unread ? 'type-body-strong' : 'type-body')}>{notification.title}</span>
        <span className='type-caption text-muted-foreground'>{meta}</span>
      </span>
      {unread && (
        <span className='mt-1.5 size-2 shrink-0 rounded-full bg-primary'>
          <span className='sr-only'>{t('shell.notifications.unread')}</span>
        </span>
      )}
    </button>
  );
}
NotificationItem.displayName = 'NotificationItem';
