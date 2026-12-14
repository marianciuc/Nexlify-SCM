import { useNavigate } from '@tanstack/react-router';
import { Info } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useZonesQuery } from '@/api/warehouse/locations';
import { useStartStocktakeMutation } from '@/api/warehouse/stocktakes';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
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

export interface NewStocktakeDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Opened from a mix-up hint: its warehouse is preselected and the two products are named as the ones to count first. */
  focus?: { warehouseId?: string; products: string[] };
}

/** DLG-308 Nowa inwentaryzacja (84 DLG-308.01 Rozpocznij → SCR-312, .02 Anuluj). */
export function NewStocktakeDialog({ open, onOpenChange, focus }: NewStocktakeDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const mutation = useStartStocktakeMutation();
  const toError = useWarehouseError();
  const counterName = displayName(useAuthStore(state => state.userData));
  const warehousesQuery = useSellerWarehousesQuery();
  const warehouses = React.useMemo(() => warehousesQuery.data ?? [], [warehousesQuery.data]);
  const [warehouseCode, setWarehouseCode] = React.useState('');
  const warehouse =
    warehouses.find(w => w.code === warehouseCode) ??
    warehouses.find(w => w.id === focus?.warehouseId) ??
    warehouses[0];
  const zonesQuery = useZonesQuery(warehouse?.id);
  const zones = zonesQuery.data ?? [];
  const [scope, setScope] = React.useState(ALL);
  const [blind, setBlind] = React.useState(true);

  React.useEffect(() => {
    if (!open) return;
    setWarehouseCode('');
    setScope(ALL);
    setBlind(true);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const changeWarehouse = (code: string) => {
    setWarehouseCode(code);
    setScope(ALL);
  };

  const submit = () =>
    mutation.mutate(
      { warehouseCode: warehouse?.code ?? '', zoneId: scope === ALL ? null : scope, blind, counterName },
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
      submitDisabled={!warehouse}
      error={toError(mutation.error)}
    >
      <Field label={t('warehouse.stocktake.newDialog.warehouse')} required className='sm:max-w-60'>
        <Select value={warehouse?.code ?? ''} onValueChange={changeWarehouse}>
          <SelectTrigger className='w-full'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {warehouses.map(w => (
              <SelectItem key={w.code} value={w.code}>
                {`${w.code} · ${w.name}`}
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
                {t('warehouse.stocktake.newDialog.zoneOption', { zone: zone.code, name: zone.name })}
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
      {focus && focus.products.length > 0 ? (
        <InfoNote icon={Info}>
          {t('warehouse.stocktake.newDialog.focus', { products: focus.products.join(' · ') })}
        </InfoNote>
      ) : null}
      <InfoNote icon={Info}>{t('warehouse.stocktake.newDialog.note')}</InfoNote>
    </FormDialog>
  );
}
