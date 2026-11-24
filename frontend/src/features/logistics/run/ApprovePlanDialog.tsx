import { Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useApprovePlanMutation, type PlanningRun } from '@/api/logistics';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { formatDelta } from '@/lib/format';

import { useLogisticsFormat } from '../shared/format';

export interface ApprovePlanDialogProps {
  run: PlanningRun;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-403 Zatwierdź plan: N trips, dock slot proposals, CMR — then "Plan zatwierdzony — N kursy" (84 DLG-403.01). */
export function ApprovePlanDialog({ run, open, onOpenChange }: ApprovePlanDialogProps) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const approve = useApprovePlanMutation();
  const [error, setError] = React.useState<OperationError | null>(null);

  React.useEffect(() => {
    if (open) setError(null);
  }, [open]);

  const cost = run.trips.reduce((sum, trip) => sum + trip.cost, 0);
  const saving = run.soloCost - cost;
  const breakdown = (['SEMI', 'TRUCK', 'VAN'] as const)
    .map(type => [type, run.trips.filter(trip => trip.vehicleType === type).length] as const)
    .filter(([, n]) => n > 0)
    .map(([type, n]) => `${n} ${type}`)
    .join(', ');
  const tripsText = t('logistics.common.trips', { count: run.trips.length });

  const rows: [string, string][] = [
    [
      t('logistics.approve.trips'),
      t('logistics.approve.tripsValue', { count: run.trips.length, breakdown }),
    ],
    [
      t('logistics.approve.shipments'),
      t('logistics.approve.shipmentsValue', {
        assigned: run.shipmentsCount - run.unassigned.length,
        total: run.shipmentsCount,
      }),
    ],
    [t('logistics.approve.cost'), t('logistics.approve.costValue', { amount: fmt.money(cost) })],
    [
      t('logistics.approve.savings'),
      t('logistics.approve.savingsValue', {
        amount: fmt.money(saving),
        percent: formatDelta((saving / run.soloCost) * 100, { maximumFractionDigits: 0 }).replace(
          /^\+/,
          ''
        ),
      }),
    ],
  ];

  const submit = async () => {
    setError(null);
    try {
      await approve.mutateAsync({ runId: run.id });
      onOpenChange(false);
      toast.success(t('logistics.approve.toast', { trips: tripsText }));
    } catch (e) {
      setError(
        isApiError(e) && e.status === 409
          ? {
              title: t('logistics.common.conflictTitle'),
              description: t('logistics.common.conflictBody'),
            }
          : { title: t('dialog.operationError') }
      );
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.approve.title', { number: run.number })}
      description={t('logistics.approve.description', { trips: tripsText })}
      submitLabel={t('logistics.approve.submit')}
      onSubmit={() => void submit()}
      submitting={approve.isPending}
      error={error}
    >
      <dl className='grid gap-2'>
        {rows.map(([label, value]) => (
          <div key={label} className='flex items-baseline justify-between gap-4'>
            <dt className='type-body text-muted-foreground'>{label}</dt>
            <dd className='type-body-strong text-right tabular-nums text-foreground'>{value}</dd>
          </div>
        ))}
      </dl>
      <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
        <Lock aria-hidden className='mt-0.5 size-3.5 shrink-0' />
        {t('logistics.approve.lockNote')}
      </p>
    </FormDialog>
  );
}
