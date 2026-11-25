import { useNavigate } from '@tanstack/react-router';
import { Info } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { WAREHOUSE_NAMES } from '@/api/warehouse/batches';
import { STOCKTAKE_ZONES, useStartStocktakeMutation } from '@/api/warehouse/stocktakes';
import { InfoNote } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { SwitchField } from '@/components/forms/SwitchField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { displayName } from '@/components/shell/session-helpers';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import useAuthStore from '@/service/auth/auth-store';

import { useWarehouseError } from '../shared/errors';

import { stocktakePath } from './stocktake-model';

const ALL = 'ALL';
const WAREHOUSES = Object.keys(WAREHOUSE_NAMES);

export interface NewStocktakeDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-308 Nowa inwentaryzacja (84 DLG-308.01 Rozpocznij → SCR-312, .02 Anuluj). */
export function NewStocktakeDialog({ open, onOpenChange }: NewStocktakeDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const mutation = useStartStocktakeMutation();
  const toError = useWarehouseError();
  const counterName = displayName(useAuthStore(state => state.userData));
  const [warehouse, setWarehouse] = React.useState(WAREHOUSES[0]!);
  const zones = STOCKTAKE_ZONES.filter(z => z.warehouseCode === warehouse);
  const [scope, setScope] = React.useState(zones[0]?.id ?? ALL);
  const [blind, setBlind] = React.useState(true);

  React.useEffect(() => {
    if (!open) return;
    setWarehouse(WAREHOUSES[0]!);
    setScope(STOCKTAKE_ZONES.find(z => z.warehouseCode === WAREHOUSES[0])?.id ?? ALL);
    setBlind(true);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const changeWarehouse = (code: string) => {
    setWarehouse(code);
    setScope(STOCKTAKE_ZONES.find(z => z.warehouseCode === code)?.id ?? ALL);
  };

  const submit = () =>
    mutation.mutate(
      { warehouseCode: warehouse, zoneId: scope === ALL ? null : scope, blind, counterName },
      {
        onSuccess: created => {
          toast.success(t('warehouse.stocktake.newDialog.started', { number: created.number }));
          // Replaces `?dialog=DLG-308` — Back from the sheet returns to the list.
          void navigate({ to: stocktakePath(created.id), replace: true });
        },
      }
    );

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.stocktake.newDialog.title')}
      description={t('warehouse.stocktake.newDialog.description')}
      submitLabel={t('warehouse.stocktake.newDialog.submit')}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <Field label={t('warehouse.stocktake.newDialog.warehouse')} required className='sm:max-w-60'>
        <Select value={warehouse} onValueChange={changeWarehouse}>
          <SelectTrigger className='w-full'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {WAREHOUSES.map(code => (
              <SelectItem key={code} value={code}>
                {`${code} · ${WAREHOUSE_NAMES[code]}`}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('warehouse.stocktake.newDialog.scope')} required className='sm:max-w-60'>
        <Select value={scope} onValueChange={setScope}>
          <SelectTrigger className='w-full'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {zones.map(zone => (
              <SelectItem key={zone.id} value={zone.id}>
                {t('warehouse.stocktake.newDialog.zoneOption', {
                  zone: zone.prefix,
                  kind: zone.kind,
                  count: zone.positions,
                })}
              </SelectItem>
            ))}
            <SelectItem value={ALL}>{t('warehouse.stocktake.newDialog.allOption')}</SelectItem>
          </SelectContent>
        </Select>
      </Field>
      <SwitchField
        label={t('warehouse.stocktake.newDialog.blind')}
        description={t('warehouse.stocktake.newDialog.blindHint')}
        checked={blind}
        onCheckedChange={setBlind}
      />
      <InfoNote icon={Info}>{t('warehouse.stocktake.newDialog.note')}</InfoNote>
    </FormDialog>
  );
}
