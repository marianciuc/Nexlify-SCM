import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Eye, Inbox, Plus, Send } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { useFleetDriversQuery, type FleetDriver } from '@/api/logistics';
import {
  ActionsCell,
  MonoCell,
  StatusCell,
  TextCell,
  type RowAction,
} from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast, useUrlDialog } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { EMPTY_VALUE } from '@/lib/format';
import { ListPage } from '@/patterns';


import { useLogisticsPath } from '../shared/base';

import { DriverDialog } from './DriverDialog';

const col = createColumnHelper<FleetDriver>();

/** SCR-411 Kierowcy (/logistics/drivers): DRIVER accounts, depot, status, next trip (82); DLG-408 via `?dialog=DLG-408`. */
export function DriversScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const navigate = useNavigate();
  const query = useFleetDriversQuery();
  const dialog = useUrlDialog('DLG-408');

  const columns = React.useMemo(
    () => [
      col.accessor('name', {
        header: t('logistics.driverList.col.name'),
        meta: { mobile: 'title' },
        cell: c => <TextCell className='font-medium'>{c.getValue()}</TextCell>,
      }),
      col.accessor('phone', {
        header: t('logistics.driverList.col.phone'),
        meta: { width: '170px', mobile: 'subtitle' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.accessor('depot', {
        header: t('logistics.driverList.col.depot'),
        meta: { width: '90px' },
        cell: c => <TextCell>{c.getValue() ?? EMPTY_VALUE}</TextCell>,
      }),
      col.accessor('status', {
        header: t('logistics.driverList.col.status'),
        meta: { type: 'status', width: '150px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='fleetDriver' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.accessor('nextTripId', {
        header: t('logistics.driverList.col.nextTrip'),
        meta: { type: 'mono', width: '150px' },
        cell: c =>
          c.getValue() ? (
            <MonoCell>{c.getValue()}</MonoCell>
          ) : (
            <TextCell className='text-muted-foreground'>{EMPTY_VALUE}</TextCell>
          ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => {
          const d = c.row.original;
          const actions: RowAction[] = [];
          if (d.nextTripId)
            actions.push({
              label: t('logistics.driverList.openTrip'),
              icon: Eye,
              onSelect: () => void navigate({ to: lp('/routes/$routeId'), params: { routeId: d.nextTripId! } }),
            });
          // No resend endpoint in logistic (POST /drivers/invitations answers 409 EMAIL_TAKEN): demo only.
          if (d.status === 'INVITED' && fixturesEnabled())
            actions.push({
              label: t('logistics.driverList.resend'),
              icon: Send,
              onSelect: () => toast.success(t('logistics.driverList.resent'), { description: d.email }),
            });
          return actions.length ? <ActionsCell actions={actions} /> : null;
        },
      }),
    ],
    [t, navigate, lp]
  );

  return (
    <>
      <ListPage
        header={{
          title: t('logistics.driverList.title'),
          subtitle: t('logistics.driverList.subtitle'),
          actions: (
            <Button onClick={dialog.openDialog}>
              <Plus aria-hidden />
              {t('logistics.driverList.add')}
            </Button>
          ),
        }}
        table={{
          label: t('logistics.driverList.label'),
          columns,
          data: query.data ?? [],
          getRowId: d => d.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          empty: (
            <EmptyState
              size='inline'
              icon={Inbox}
              title={t('logistics.driverList.empty')}
              description={t('logistics.driverList.emptyBody')}
            />
          ),
        }}
      />
      <DriverDialog open={dialog.open} onOpenChange={dialog.onOpenChange} />
    </>
  );
}
