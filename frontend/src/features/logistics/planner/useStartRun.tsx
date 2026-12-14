import { Link, useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useStartPlanningRunMutation } from '@/api/logistics';
import { toast } from '@/components/overlays';
import { nextAllowedAt, transportErrorCopy } from '@/features/transport/transport-errors';

import { useLogisticsPath } from '../shared/base';

import { useRunCooldown, useRunCooldownStore } from './run-cooldown';

/**
 * "Uruchom planowanie" (84 SCR-402.03 / DLG-401.01 → SCR-403): starts a run for the pool date and opens its
 * result screen, which follows QUEUED → MATRIX → SOLVING. 409 = a run for that date is still open (flow 45).
 */
export function useStartRun() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const navigate = useNavigate();
  const mutation = useStartPlanningRunMutation();
  const cooldown = useRunCooldown();
  const block = useRunCooldownStore(state => state.block);

  const start = async (date: string) => {
    try {
      const run = await mutation.mutateAsync({ date });
      await navigate({ to: lp('/planner/runs/$runId'), params: { runId: run.id } });
    } catch (error) {
      if (isApiError(error) && error.code === 'PLANNING_RUN_EXISTS') {
        toast.warning(t('logistics.planner.errors.exists'), {
          description: (
            <span>
              {t('logistics.planner.errors.existsBody', { number: error.detail })}{' '}
              <Link
                to={lp('/planner/runs/$runId')}
                params={{ runId: error.detail }}
                className='font-medium underline'
              >
                {t('logistics.planner.errors.open')}
              </Link>
            </span>
          ),
        });
      } else if (isApiError(error) && error.code === 'POOL_EMPTY') {
        toast.warning(t('logistics.planner.errors.poolEmpty'), {
          description: t('logistics.planner.errors.poolEmptyBody'),
        });
      } else if (isApiError(error) && error.code === 'PLANNING_RUN_TOO_SOON') {
        const at = nextAllowedAt(error);
        if (at) block(at);
        const copy = transportErrorCopy(t, error);
        toast.warning(copy.title, { description: copy.description });
      } else if (isApiError(error) && error.code === 'PLANNING_POOL_TOO_LARGE') {
        const copy = transportErrorCopy(t, error);
        toast.warning(copy.title, { description: copy.description });
      } else {
        toast.error(t('dialog.operationError'), { onRetry: () => void start(date) });
      }
    }
  };

  return { start, pending: mutation.isPending, blocked: cooldown.blocked, blockedUntil: cooldown.until };
}
