import { Bell } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useNotificationFeed } from '@/api/notifications';
import { NotificationsPanel } from '@/components/shell/NotificationsPanel';
import { Button } from '@/components/ui/button';
import { stompService } from '@/service/websocket/stomp-client';

/** Topbar bell (84 SCR-009.03): red dot = unread; opens DRW-001. Starts the STOMP connection once. */
export function NotificationBell() {
  const { t } = useTranslation();
  const [open, setOpen] = React.useState(false);
  const { unreadCount } = useNotificationFeed();

  React.useEffect(() => {
    stompService.connect();
  }, []);

  return (
    <>
      <Button
        variant='ghost'
        size='icon'
        className='relative'
        aria-haspopup='dialog'
        aria-expanded={open}
        aria-label={t('shell.topbar.notifications', { count: unreadCount })}
        onClick={() => setOpen(true)}
      >
        <Bell aria-hidden />
        {unreadCount > 0 && (
          <span aria-hidden className='absolute top-1.5 right-2 size-2 rounded-full bg-destructive ring-2 ring-background' />
        )}
      </Button>
      <NotificationsPanel open={open} onOpenChange={setOpen} />
    </>
  );
}

export default NotificationBell;
