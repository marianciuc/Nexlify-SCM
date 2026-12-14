import { createColumnHelper } from '@tanstack/react-table';
import { Inbox, Pencil, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useDepotsQuery, type Depot } from '@/api/logistics';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { MapPanel } from '@/components/domain/logistics';
import { EmptyState } from '@/components/feedback/EmptyState';
import { useUrlDialog } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { HistoryPanel } from '@/features/transport/history/HistoryPanel';
import { formatNumber } from '@/lib/format';
import { DashboardPage } from '@/patterns';


import { DepotDialog } from './DepotDialog';

type DepotRow = Depot & { vehicles: number };
const col = createColumnHelper<DepotRow>();

/** SCR-412 Bazy (depoty) (/logistics/depots): depots on the map and in the table (82); DLG-409 via `?dialog=DLG-409`. */
export function DepotsScreen() {
  const { t } = useTranslation();
  const query = useDepotsQuery();
  const dialog = useUrlDialog('DLG-409');
  const [editing, setEditing] = React.useState<Depot | null>(null);
  const depots = React.useMemo(() => query.data ?? [], [query.data]);
  const { openDialog } = dialog;
  const edit = React.useCallback(
    (d: Depot | null) => {
      setEditing(d);
      openDialog();
    },
    [openDialog]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('code', {
        header: t('logistics.depots.col.code'),
        meta: { type: 'mono', width: '80px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('address', {
        header: t('logistics.depots.col.address'),
        meta: { mobile: 'subtitle' },
        cell: c => <TextCell title={c.getValue()}>{c.getValue()}</TextCell>,
      }),
      col.accessor('vehicles', {
        header: t('logistics.depots.col.vehicles'),
        meta: { type: 'number', width: '90px' },
        cell: c => <NumberCell>{formatNumber(c.getValue())}</NumberCell>,
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell actions={[{ label: t('logistics.depots.edit'), icon: Pencil, onSelect: () => edit(c.row.original) }]} />
        ),
      }),
    ],
    [t, edit]
  );

  return (
    <DashboardPage
      header={{
        title: t('logistics.depots.title'),
        subtitle: t('logistics.depots.subtitle'),
        actions: (
          <Button onClick={() => edit(null)}>
            <Plus aria-hidden />
            {t('logistics.depots.add')}
          </Button>
        ),
      }}
    >
      <div className='grid min-w-0 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_520px]'>
        <MapPanel
          mode={query.isLoading ? 'loading' : 'routes'}
          label={t('logistics.depots.mapLabel')}
          height={420}
          depots={depots.map(d => ({ id: d.code, name: d.name, detail: d.address, lat: d.lat, lng: d.lng }))}
        />
        <DataTable
          label={t('logistics.depots.label')}
          columns={columns}
          data={depots}
          getRowId={d => d.code}
          loading={query.isLoading}
          loadingRows={3}
          error={query.isError ? { onRetry: () => void query.refetch() } : null}
          onRowClick={edit}
          empty={<EmptyState size='inline' icon={Inbox} title={t('logistics.depots.empty')} />}
        />
      </div>
      <DepotDialog
        open={dialog.open}
        onOpenChange={next => {
          dialog.onOpenChange(next);
          if (!next) setEditing(null);
        }}
        depot={editing}
      />
      <HistoryPanel entityType='DEPOT' />
    </DashboardPage>
  );
}
