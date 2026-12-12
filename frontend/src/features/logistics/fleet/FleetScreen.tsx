import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Eye, Inbox, Layers, Pencil, Plus, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { OPS_TODAY, useDepotsQuery, useVehiclesQuery, useVehicleTypesQuery, type FleetVehicle } from '@/api/logistics';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { useUrlDialog } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { EMPTY_VALUE } from '@/lib/format';
import { ListPage } from '@/patterns';

import { useIsPartnerWorkspace, useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';
import { VehicleStatusChip } from '../shared/OpsStatusChip';

import { VehicleDialog } from './VehicleDialog';

const col = createColumnHelper<FleetVehicle>();

/** SCR-408 Flota (/logistics/fleet): plate, type, depot, status, next trip (82); DLG-406 via `?dialog=DLG-406`. */
export function FleetScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const partner = useIsPartnerWorkspace();
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = useVehiclesQuery();
  const types = useVehicleTypesQuery();
  const depots = useDepotsQuery();
  const dialog = useUrlDialog('DLG-406');
  const [editing, setEditing] = React.useState<FleetVehicle | null>(null);

  const vehicles = React.useMemo(() => query.data ?? [], [query.data]);
  const typeLabel = React.useCallback(
    (code: string) => types.data?.find(type => type.code === code)?.label ?? code,
    [types.data]
  );
  const open = React.useCallback(
    (v: FleetVehicle) => void navigate({ to: lp('/fleet/$vehicleId'), params: { vehicleId: v.id } }),
    [navigate, lp]
  );
  const { openDialog } = dialog;
  const edit = React.useCallback(
    (v: FleetVehicle | null) => {
      setEditing(v);
      openDialog();
    },
    [openDialog]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('plate', {
        header: t('logistics.fleetList.col.plate'),
        meta: { type: 'mono', width: '140px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('typeCode', {
        header: t('logistics.fleetList.col.type'),
        meta: { mobile: 'subtitle' },
        cell: c => <TextCell>{typeLabel(c.getValue())}</TextCell>,
      }),
      col.accessor('depot', {
        header: t('logistics.fleetList.col.depot'),
        meta: { width: '100px' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.accessor('status', {
        header: t('logistics.fleetList.col.status'),
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <VehicleStatusChip status={c.getValue()} serviceUntil={c.row.original.serviceUntil} />
          </StatusCell>
        ),
      }),
      col.accessor('nextTrip', {
        header: t('logistics.fleetList.col.nextTrip'),
        meta: { width: '180px' },
        cell: c => {
          const next = c.getValue();
          return (
            <TextCell className={next ? undefined : 'text-muted-foreground'}>
              {next
                ? t('logistics.fleetList.nextTrip', {
                    trip: next.id,
                    date: next.date === OPS_TODAY ? t('logistics.fleetList.today') : fmt.shortDate(next.date).slice(0, 5),
                  })
                : EMPTY_VALUE}
            </TextCell>
          );
        },
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[
              { label: t('logistics.fleetList.open'), icon: Eye, onSelect: () => open(c.row.original) },
              { label: t('logistics.fleetList.edit'), icon: Pencil, onSelect: () => edit(c.row.original) },
            ]}
          />
        ),
      }),
    ],
    [t, fmt, typeLabel, open, edit]
  );

  const depotCount = depots.data?.length ?? new Set(vehicles.map(v => v.depot)).size;

  return (
    <>
      <ListPage
        header={{
          title: t('logistics.fleetList.title'),
          subtitle: query.isLoading
            ? undefined
            : t('logistics.fleetList.subtitle', {
                vehicles: t('logistics.fleetList.vehicles', { count: vehicles.length }),
                depots: t('logistics.fleetList.depots', { count: depotCount }),
              }),
          actions: (
            <>
              <Link to={lp('/depots')} className={buttonVariants({ variant: 'ghost' })}>
                <Warehouse aria-hidden />
                {t('logistics.fleetList.depotsLink')}
              </Link>
              {partner ? null : (
                <Link to={lp('/fleet/types')} className={buttonVariants({ variant: 'outline' })}>
                  <Layers aria-hidden />
                  {t('logistics.fleetList.types')}
                </Link>
              )}
              <Button onClick={() => edit(null)}>
                <Plus aria-hidden />
                {t('logistics.fleetList.add')}
              </Button>
            </>
          ),
        }}
        table={{
          label: t('logistics.fleetList.label'),
          columns,
          data: vehicles,
          getRowId: v => v.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: open,
          empty: (
            <EmptyState
              size='inline'
              icon={Inbox}
              title={t('logistics.fleetList.empty')}
              description={t('logistics.fleetList.emptyBody')}
            />
          ),
        }}
      />
      <VehicleDialog
        open={dialog.open}
        onOpenChange={next => {
          dialog.onOpenChange(next);
          if (!next) setEditing(null);
        }}
        vehicle={editing}
      />
    </>
  );
}
