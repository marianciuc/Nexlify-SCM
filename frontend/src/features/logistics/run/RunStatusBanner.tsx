import { CircleAlert, CircleCheck, Info, TriangleAlert } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { PlanningRun } from '@/api/logistics';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';

/**
 * SCR-403 state banners (82 SCR-403 S/X): PROPOSED, APPROVED, REJECTED, FAILED and the FALLBACK matrix warning.
 * Figma S1–S4 / X1 (132:48138…49025).
 */
export function RunStatusBanner({
  run,
  onRetry,
  retrying,
}: {
  run: PlanningRun;
  onRetry: () => void;
  retrying: boolean;
}) {
  const { t } = useTranslation();
  const banners: React.ReactNode[] = [];

  if (run.status === 'PROPOSED')
    banners.push(
      <Alert key='proposed' tone='info' layout='banner'>
        <Info aria-hidden />
        <AlertTitle>{t('logistics.run.banner.proposedTitle')}</AlertTitle>
        <AlertDescription>{t('logistics.run.banner.proposedBody')}</AlertDescription>
      </Alert>
    );
  if (run.status === 'APPROVED')
    banners.push(
      <Alert key='approved' tone='success' layout='banner'>
        <CircleCheck aria-hidden />
        <AlertTitle>{t('logistics.run.banner.approvedTitle')}</AlertTitle>
        <AlertDescription>{t('logistics.run.banner.approvedBody')}</AlertDescription>
      </Alert>
    );
  if (run.status === 'REJECTED')
    banners.push(
      <Alert key='rejected' tone='warning' layout='banner'>
        <TriangleAlert aria-hidden />
        <AlertTitle>{t('logistics.run.banner.rejectedTitle')}</AlertTitle>
        <AlertDescription>
          {t('logistics.run.banner.rejectedBody')}
          {run.rejectReason
            ? ` ${t(`logistics.reject.reasons.${run.rejectReason}`)}${run.rejectComment ? ` — ${run.rejectComment}` : ''}`
            : ''}
        </AlertDescription>
      </Alert>
    );
  if (run.status === 'FAILED')
    banners.push(
      <Alert key='failed' tone='danger' layout='banner'>
        <CircleAlert aria-hidden />
        <AlertTitle>{t('logistics.run.banner.failedTitle')}</AlertTitle>
        <AlertDescription>
          {t('logistics.run.banner.failedBody', { error: run.error ?? 'FAILED' })}
        </AlertDescription>
        <AlertAction>
          <Button size='sm' variant='outline' onClick={onRetry} loading={retrying}>
            {t('logistics.run.retry')}
          </Button>
        </AlertAction>
      </Alert>
    );
  if (run.matrixSource === 'FALLBACK' && run.status !== 'FAILED')
    banners.push(
      <Alert key='fallback' tone='warning' layout='banner'>
        <TriangleAlert aria-hidden />
        <AlertTitle>{t('logistics.run.banner.fallbackTitle')}</AlertTitle>
        <AlertDescription>{t('logistics.run.banner.fallbackBody')}</AlertDescription>
      </Alert>
    );

  if (banners.length === 0) return null;
  return <div className='flex flex-col'>{banners}</div>;
}
