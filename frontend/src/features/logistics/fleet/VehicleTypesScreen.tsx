import { createColumnHelper } from '@tanstack/react-table';
import { Info, Pencil } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useVehicleTypesQuery, type VehicleTypeSpec } from '@/api/logistics';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { InfoNote } from '@/components/feedback/Notice';
import { BackLink } from '@/components/navigation/BackLink';
import { useUrlDialog } from '@/components/overlays';
import { EMPTY_VALUE, formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns';


import { useLogisticsPath } from '../shared/base';

import { VehicleTypeDialog } from './VehicleTypeDialog';

const col = createColumnHelper<VehicleTypeSpec>();

/** SCR-410 Typy pojazdów (/logistics/fleet/types): VRP parameters per type (82); DLG-407 via `?dialog=DLG-407`. */
export function VehicleTypesScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const query = useVehicleTypesQuery();
  const dialog = useUrlDialog('DLG-407');
  const [code, setCode] = React.useState<string | null>(null);
  const types = React.useMemo(() => query.data ?? [], [query.data]);
  const editing = types.find(type => type.code === code) ?? types.find(type => type.code === 'TRUCK_12T') ?? null;
  const { openDialog } = dialog;
  const edit = React.useCallback(
    (type: VehicleTypeSpec) => {
      setCode(type.code);
      openDialog();
    },
    [openDialog]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('label', {
        header: t('logistics.vehicleTypes.col.type'),
        meta: { mobile: 'title' },
        cell: c => <TextCell className='font-medium'>{c.getValue()}</TextCell>,
      }),
      col.accessor('payloadKg', {
        header: t('logistics.vehicleTypes.col.payload'),
        meta: { type: 'number', width: '120px', mobile: 'subtitle' },
        cell: c => <NumberCell>{formatQuantity(c.getValue(), 'kg')}</NumberCell>,
      }),
      col.accessor('pallets', {
        header: t('logistics.vehicleTypes.col.pallets'),
        meta: { type: 'number', width: '90px' },
        cell: c => <NumberCell>{formatNumber(c.getValue())}</NumberCell>,
      }),
      col.accessor('ldm', {
        header: t('logistics.vehicleTypes.col.ldm'),
        meta: { type: 'number', width: '90px' },
        cell: c => (
<NumberCell>{`${formatNumber(c.getValue(), { minimumFractionDigits: 1, maximumFractionDigits: 1 })} m`}</NumberCell>
        ),
      }),
      col.accessor('profile', {
        header: t('logistics.vehicleTypes.col.profile'),
        meta: { type: 'mono', width: '120px' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('ratePerKm', {
        header: t('logistics.vehicleTypes.col.rate'),
        meta: { type: 'number', width: '120px' },
        cell: c => <NumberCell>{t('logistics.vehicleTypes.perKm', { value: formatMoney(c.getValue()) })}</NumberCell>,
      }),
      col.accessor('co2PerKm', {
        header: t('logistics.vehicleTypes.col.co2'),
        meta: { type: 'number', width: '100px' },
        cell: c => <NumberCell>{formatQuantity(c.getValue(), 'kg', { maximumFractionDigits: 2 })}</NumberCell>,
      }),
      col.accessor('sealRequired', {
        header: t('logistics.vehicleTypes.col.seal'),
        meta: { width: '90px', mobile: 'trailing' },
        cell: c => (
          <TextCell className={c.getValue() ? undefined : 'text-muted-foreground'}>
            {c.getValue() ? t('logistics.vehicleTypes.yes') : EMPTY_VALUE}
          </TextCell>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[{ label: t('logistics.vehicleTypes.edit'), icon: Pencil, onSelect: () => edit(c.row.original) }]}
          />
        ),
      }),
    ],
    [t, edit]
  );

  return (
    <div className='flex min-w-0 flex-col gap-4'>
      <ListPage
        header={{
          eyebrow: <BackLink to={lp('/fleet')}>{t('logistics.vehicleTypes.back')}</BackLink>,
          title: t('logistics.vehicleTypes.title'),
          subtitle: t('logistics.vehicleTypes.subtitle'),
        }}
        table={{
          label: t('logistics.vehicleTypes.label'),
          columns,
          data: types,
          getRowId: type => type.code,
          loading: query.isLoading,
          loadingRows: 4,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: edit,
        }}
      />
      {types.some(type => type.optional) ? <InfoNote icon={Info}>{t('logistics.vehicleTypes.optionalNote')}</InfoNote> : null}
      <VehicleTypeDialog type={editing} open={dialog.open} onOpenChange={dialog.onOpenChange} />
    </div>
  );
}
