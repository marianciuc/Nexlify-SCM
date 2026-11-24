import { Info, LogOut, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Progress } from '@/components/ui/progress';

export interface SessionExpiryDialogProps {
  open: boolean;
  /** Seconds left until automatic sign-out. */
  secondsLeft: number;
  /** Length of the warning window in seconds (progress bar = secondsLeft / totalSeconds). */
  totalSeconds: number;
  onExtend: () => void;
  onLogout: () => void;
  extending?: boolean;
}

const mmss = (seconds: number) => {
  const s = Math.max(0, Math.round(seconds));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
};

/** DLG-001 Sesja wkrótce wygaśnie (Dialog sm 400): countdown, "Wyloguj" / "Przedłuż sesję". */
export function SessionExpiryDialog({ open, secondsLeft, totalSeconds, onExtend, onLogout, extending }: SessionExpiryDialogProps) {
  const { t } = useTranslation();
  const time = mmss(secondsLeft);
  const percent = totalSeconds > 0 ? Math.min(100, Math.max(0, (secondsLeft / totalSeconds) * 100)) : 0;

  return (
    <Dialog open={open} onOpenChange={(next) => (!next ? onExtend() : undefined)}>
      <DialogContent data-slot='session-expiry-dialog' className='gap-4 sm:max-w-100'>
        <DialogHeader className='gap-1 pr-8'>
          <DialogTitle className='type-heading-3'>{t('shell.session.title')}</DialogTitle>
          <DialogDescription className='type-body'>{t('shell.session.description', { time })}</DialogDescription>
        </DialogHeader>
        <div className='grid gap-1.5'>
          <div className='type-caption flex justify-between text-muted-foreground'>
            <span>{t('shell.session.remaining')}</span>
            <span className='type-caption-strong text-foreground tabular-nums' aria-live='polite'>
              {time}
            </span>
          </div>
          <Progress
            value={percent}
            aria-label={t('shell.session.remaining')}
            className='h-1.5 bg-muted *:data-[slot=progress-indicator]:bg-warning'
          />
        </div>
        <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <Info aria-hidden className='mt-px size-4 shrink-0' />
          {t('shell.session.note')}
        </p>
        <DialogFooter className='gap-2 sm:space-x-0'>
          <Button variant='ghost' onClick={onLogout}>
            <LogOut aria-hidden />
            {t('shell.session.logout')}
          </Button>
          <Button onClick={onExtend} loading={extending}>
            <RefreshCw aria-hidden />
            {t('shell.session.extend')}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
SessionExpiryDialog.displayName = 'SessionExpiryDialog';
