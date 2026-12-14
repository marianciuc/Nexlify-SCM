import { Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSaveRebalanceThresholdsMutation, type RebalanceThresholds } from '@/api/warehouse/rebalance';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { SwitchField } from '@/components/forms/SwitchField';
import { DetailSheet } from '@/components/overlays/DetailSheet';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import useAuthStore from '@/service/auth/auth-store';

import { useWarehouseError } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';

export interface ThresholdsDrawerProps {
  thresholds: RebalanceThresholds;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DRW-301 Progi rebalansowania (84 DRW-301.01 Zapisz → toast „Zapisano progi”). */
export function ThresholdsDrawer({ thresholds, open, onOpenChange }: ThresholdsDrawerProps) {
  const { t } = useTranslation();
  const mutation = useSaveRebalanceThresholdsMutation();
  const toError = useWarehouseError();
  const company = useAuthStore(state => state.userData?.companyName) ?? '';
  const [draft, setDraft] = React.useState(thresholds);

  React.useEffect(() => {
    if (!open) return;
    setDraft(thresholds);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the drawer opens
  }, [open]);

  // min < target < max, otherwise proposals could never be generated.
  const targetError =
    draft.targetCoverDays <= draft.minCoverDays || draft.targetCoverDays >= draft.maxCoverDays
      ? t('warehouse.rebalance.thresholds.targetRange')
      : undefined;
  const maxError =
    draft.maxCoverDays <= draft.minCoverDays ? t('warehouse.rebalance.thresholds.maxAboveMin') : undefined;
  const set = (key: 'minCoverDays' | 'maxCoverDays' | 'targetCoverDays') => (value: number) =>
    setDraft(prev => ({ ...prev, [key]: value }));
  const days = t('warehouse.rebalance.thresholds.days');

  const save = () => {
    if (targetError || maxError) return;
    mutation.mutate(draft, {
      onSuccess: () => {
        toast.success(t('warehouse.rebalance.thresholds.saved'));
        onOpenChange(false);
      },
    });
  };

  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      width={480}
      title={t('warehouse.rebalance.thresholds.title')}
      description={t('warehouse.rebalance.thresholds.description', { company })}
      footer={
        <>
          <Button variant='ghost' onClick={() => onOpenChange(false)}>
            {t('warehouse.rebalance.thresholds.cancel')}
          </Button>
          <Button onClick={save} loading={mutation.isPending} disabled={Boolean(targetError || maxError)}>
            <Save aria-hidden />
            {t('warehouse.rebalance.thresholds.save')}
          </Button>
        </>
      }
    >
      <div className='flex flex-col gap-5'>
        <OperationErrorBanner error={toError(mutation.error)} />
        <Field label={t('warehouse.rebalance.thresholds.min')}>
          <NumberStepper
            value={draft.minCoverDays}
            onValueChange={set('minCoverDays')}
            min={1}
            max={90}
            unit={days}
            hint={days}
            aria-label={t('warehouse.rebalance.thresholds.min')}
          />
        </Field>
        <Field label={t('warehouse.rebalance.thresholds.max')}>
          <NumberStepper
            value={draft.maxCoverDays}
            onValueChange={set('maxCoverDays')}
            min={2}
            max={180}
            unit={days}
            hint={days}
            error={maxError}
            aria-label={t('warehouse.rebalance.thresholds.max')}
          />
        </Field>
        <Field label={t('warehouse.rebalance.thresholds.target')}>
          <NumberStepper
            value={draft.targetCoverDays}
            onValueChange={set('targetCoverDays')}
            min={1}
            max={180}
            unit={days}
            hint={days}
            error={targetError}
            aria-label={t('warehouse.rebalance.thresholds.target')}
          />
        </Field>
        <SwitchField
          label={t('warehouse.rebalance.thresholds.auto')}
          checked={draft.autoPropose}
          onCheckedChange={autoPropose => setDraft(prev => ({ ...prev, autoPropose }))}
        />
      </div>
    </DetailSheet>
  );
}
