import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowRight } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useNotificationFeed, type AppNotification } from '@/api/notifications';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { DetailSheet } from '@/components/overlays/DetailSheet';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';

import { NotificationItem } from './NotificationItem';

/** DRW-001 shows the 10 most recent notifications (82 §2.1). */
export const PANEL_LIMIT = 10;

export interface NotificationsPanelProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DRW-001 Panel powiadomień — right sheet opened from the topbar bell (84 SCR-009.03). */
export function NotificationsPanel({ open, onOpenChange }: NotificationsPanelProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const feed = useNotificationFeed();
  const items = feed.items.slice(0, PANEL_LIMIT);

  const select = (notification: AppNotification) => {
    if (!notification.read) feed.markAsRead(notification.id);
    onOpenChange(false);
    if (notification.href) void navigate({ to: notification.href });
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
  if (feed.isLoading) body = <LoadingState preset='row' count={4} />;
  else if (feed.error) body = <ErrorState size='inline' onRetry={() => void feed.refetch()} />;
  else if (items.length === 0) body = <EmptyState size='inline' title={t('shell.notifications.panelEmpty')} />;
  else
    body = (
      <ul className='-mx-2 flex flex-col gap-2'>
        {items.map((notification) => (
          <li key={notification.id}>
            <NotificationItem notification={notification} onSelect={select} className='rounded-md' />
          </li>
        ))}
      </ul>
    );

  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      width={400}
      title={t('shell.notifications.title')}
      description={t('shell.notifications.unreadCount', { count: feed.unreadCount })}
      className='[&_[data-slot=sheet-header]]:border-b-0'
      footer={
        <>
          <Button variant='ghost' size='sm' className='px-2' onClick={() => void markAll()} disabled={feed.unreadCount === 0} loading={feed.markingAll}>
            {t('shell.notifications.markAllRead')}
          </Button>
          <Link to='/notifications' onClick={() => onOpenChange(false)} className={buttonVariants({ variant: 'default', size: 'sm' })}>
            <ArrowRight aria-hidden />
            {t('shell.notifications.seeAll')}
          </Link>
        </>
      }
    >
      {body}
    </DetailSheet>
  );
}
NotificationsPanel.displayName = 'NotificationsPanel';
