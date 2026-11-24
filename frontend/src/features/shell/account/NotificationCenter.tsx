import { Link, useNavigate } from '@tanstack/react-router';
import { BellOff, Check, Settings } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { notificationTone, useNotificationFeed, type AppNotification } from '@/api/notifications';
import { PageHeader } from '@/components/layout/PageHeader';
import { toast } from '@/components/overlays/toast';
import { NotificationItem } from '@/components/shell/NotificationItem';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Card } from '@/components/ui/card';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { StateFrame } from '@/patterns/StateFrame';

export const NOTIFICATION_FILTERS = ['unread', 'all', 'orders', 'payments', 'risk'] as const;
export type NotificationFilter = (typeof NOTIFICATION_FILTERS)[number];

function matches(filter: NotificationFilter, n: AppNotification): boolean {
  switch (filter) {
    case 'unread':
      return !n.read;
    case 'orders':
      return notificationTone(n.type) === 'order';
    case 'payments':
      return notificationTone(n.type) === 'payment';
    case 'risk':
      return notificationTone(n.type) === 'risk';
    default:
      return true;
  }
}

export interface NotificationCenterProps {
  filter: NotificationFilter;
  onFilterChange: (filter: NotificationFilter) => void;
}

/** SCR-014 Centrum powiadomień (84 SCR-014.01–04): filters, mark all read, row → entity, settings link. */
export function NotificationCenter({ filter, onFilterChange }: NotificationCenterProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const feed = useNotificationFeed();
  const items = feed.items.filter((n) => matches(filter, n));

  const select = (n: AppNotification) => {
    if (!n.read) feed.markAsRead(n.id);
    if (n.href) void navigate({ to: n.href });
  };

  const markAll = async () => {
    try {
      await feed.markAllAsRead();
      toast.success(t('shell.toasts.markedRead'));
    } catch {
      toast.error(t('shell.notifications.markAllFailed'));
    }
  };

  let body: React.ReactNode;
  if (feed.isLoading) body = <StateFrame type='loading' size='section' />;
  else if (feed.error) body = <StateFrame type='error' size='section' onRetry={() => void feed.refetch()} />;
  else if (items.length === 0)
    body = (
      <StateFrame
        type='empty'
        icon={BellOff}
        title={filter === 'unread' || filter === 'all' ? t('shell.notifications.empty') : t('shell.notifications.emptyFiltered')}
      />
    );
  else
    body = (
      <Card className='gap-0 overflow-hidden p-1.5'>
        <ul aria-label={t('shell.notifications.listLabel')} className='flex flex-col gap-1.5'>
          {items.map((n) => (
            <li key={n.id}>
              <NotificationItem notification={n} onSelect={select} className='rounded-md' />
            </li>
          ))}
        </ul>
      </Card>
    );

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        title={t('shell.notifications.title')}
        subtitle={t('shell.notifications.subtitle')}
        actions={
          <>
            <Link to='/settings/notifications' className={buttonVariants({ variant: 'ghost' })}>
              <Settings aria-hidden />
              {t('shell.notifications.settings')}
            </Link>
            <Button variant='outline' onClick={() => void markAll()} disabled={feed.unreadCount === 0} loading={feed.markingAll}>
              <Check aria-hidden />
              {t('shell.notifications.markAllRead')}
            </Button>
          </>
        }
      />
      <Tabs value={filter} onValueChange={(value) => onFilterChange(value as NotificationFilter)}>
        <TabsList variant='line'>
          {NOTIFICATION_FILTERS.map((id) => (
            <TabsTrigger key={id} value={id}>
              {t(`shell.notifications.filters.${id}`)}
              {id === 'unread' && feed.unreadCount > 0 ? <TabsCount>{feed.unreadCount}</TabsCount> : null}
            </TabsTrigger>
          ))}
        </TabsList>
      </Tabs>
      {body}
    </div>
  );
}
