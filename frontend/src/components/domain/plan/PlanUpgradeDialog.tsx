import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { useAccessSubject } from '@/lib/access';

import { usePlanUpgradeStore } from './plan-upgrade-store';

/**
 * Answer to 402 PLAN_LIMIT_EXCEEDED / FEATURE_NOT_IN_PLAN / MODULE_NOT_ENABLED (WS-0). Mounted once in the root
 * route; opened by the global QueryClient error handler. OWN may change the plan, everyone else is told to ask.
 */
export function PlanUpgradeDialog() {
  const { t } = useTranslation();
  const error = usePlanUpgradeStore((state) => state.error);
  const close = usePlanUpgradeStore((state) => state.close);
  const isOwner = useAccessSubject().roles.includes('OWN');

  const moduleName =
    error?.code === 'MODULE_NOT_ENABLED'
      ? t(`company.subscription.modules.${String(error.extra.module ?? '')}.name`, { defaultValue: String(error.extra.module ?? '') })
      : null;

  const text = (() => {
    if (!error) return '';
    const extra = error.extra;
    if (error.code === 'PLAN_LIMIT_EXCEEDED') {
      const limit = String(extra.limit ?? '');
      return t('domain.planUpgrade.PLAN_LIMIT_EXCEEDED', {
        max: String(extra.max ?? ''),
        limit: t(`domain.planUpgrade.limits.${limit}`, { defaultValue: limit.toLowerCase() }),
      });
    }
    if (error.code === 'MODULE_NOT_ENABLED') {
      return t('domain.planUpgrade.MODULE_NOT_ENABLED', { module: moduleName });
    }
    return t('domain.planUpgrade.FEATURE_NOT_IN_PLAN');
  })();

  return (
    <Dialog open={error !== null} onOpenChange={(open) => (open ? undefined : close())}>
      <DialogContent data-testid='plan-upgrade-dialog'>
        <DialogHeader>
          <DialogTitle>{moduleName ? t('domain.planUpgrade.moduleTitle') : t('domain.planUpgrade.title')}</DialogTitle>
          <DialogDescription>{text}</DialogDescription>
        </DialogHeader>
        {isOwner ? null : <p className='type-body text-muted-foreground'>{t('domain.planUpgrade.askAdmin')}</p>}
        <DialogFooter>
          <Button variant='outline' onClick={close}>
            {t('domain.planUpgrade.close')}
          </Button>
          {isOwner ? (
            <Link to='/company/subscription' onClick={close} className={buttonVariants()}>
              {moduleName ? t('domain.planUpgrade.enableModule', { module: moduleName }) : t('domain.planUpgrade.change')}
            </Link>
          ) : null}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
