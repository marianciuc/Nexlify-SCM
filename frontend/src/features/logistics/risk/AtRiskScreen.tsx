import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Eye, Inbox, Zap } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAtRiskQuery, type AtRiskShipment } from '@/api/logistics';
import {
  ActionsCell,
  MonoCell,
  NumberCell,
  StatusCell,
  TextCell,
  type RowAction,
} from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { useUrlDialog } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDeliveryWindow, formatNumber, formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';
import { ListPage } from '@/patterns';


import { useLogisticsPath } from '../shared/base';

import { RiskActionDialog } from './RiskActionDialog';

const col = createColumnHelper<AtRiskShipment>();

/** SCR-415 Przesyłki zagrożone (/logistics/at-risk): MEDIUM/HIGH risk, slack, cause, action (82); DLG-410. */
export function AtRiskScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const navigate = useNavigate();
  const query = useAtRiskQuery();
  const dialog = useUrlDialog('DLG-410');
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const items = React.useMemo(() => query.data ?? [], [query.data]);
  const selected = items.find(s => s.id === selectedId) ?? items[0] ?? null;
  const { openDialog } = dialog;
  const act = React.useCallback(
    (s: AtRiskShipment) => {
      setSelectedId(s.id);
      openDialog();
    },
    [openDialog]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('number', {
        header: t('logistics.atRisk.col.shipment'),
        meta: { type: 'mono', width: '170px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('receiver', {
        header: t('logistics.atRisk.col.receiver'),
        meta: { width: '200px', mobile: 'subtitle' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.display({
        id: 'window',
        header: t('logistics.atRisk.col.window'),
        meta: { label: t('logistics.atRisk.col.window'), width: '170px' },
        cell: c => <TextCell>{formatDeliveryWindow(c.row.original.windowFrom, c.row.original.windowTo)}</TextCell>,
      }),
      col.accessor('slackMin', {
        header: t('logistics.atRisk.col.slack'),
        meta: { type: 'number', width: '90px' },
        cell: c => (
          <NumberCell className={cn(c.getValue() < 0 && 'text-status-danger-fg')}>
            {t('logistics.atRisk.slack', { value: formatNumber(c.getValue()) })}
          </NumberCell>
        ),
      }),
      col.accessor('risk', {
        header: t('logistics.atRisk.col.risk'),
        meta: { type: 'status', width: '130px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='deliveryRisk' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.accessor('cause', {
        header: t('logistics.atRisk.col.cause'),
        cell: c => (
          <span className='flex min-w-0 flex-col'>
            <TextCell title={c.getValue()}>{c.getValue()}</TextCell>
            {c.row.original.notifiedAt ? (
              <span className='type-caption text-muted-foreground'>
                {t('logistics.atRisk.notified', { time: formatTime(c.row.original.notifiedAt) })}
              </span>
            ) : null}
          </span>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => {
          const s = c.row.original;
          const actions: RowAction[] = [{ label: t('logistics.atRisk.action'), icon: Zap, onSelect: () => act(s) }];
          if (s.tripId)
            actions.push({
              label: t('logistics.atRisk.openTrip'),
              icon: Eye,
              onSelect: () => void navigate({ to: lp('/routes/$routeId'), params: { routeId: s.tripId! } }),
            });
          return <ActionsCell actions={actions} />;
        },
      }),
    ],
    [t, act, navigate, lp]
  );

  return (
    <>
      <ListPage
        header={{ title: t('logistics.atRisk.title'), subtitle: t('logistics.atRisk.subtitle') }}
        table={{
          label: t('logistics.atRisk.label'),
          columns,
          data: items,
          getRowId: s => s.id,
          loading: query.isLoading,
          loadingRows: 3,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: act,
          empty: (
            <EmptyState
              size='inline'
              icon={Inbox}
              title={t('logistics.atRisk.empty')}
              description={t('logistics.atRisk.emptyBody')}
            />
          ),
        }}
      />
      <RiskActionDialog shipment={selected} open={dialog.open} onOpenChange={dialog.onOpenChange} />
    </>
  );
}
