import { createColumnHelper } from '@tanstack/react-table';
import { CircleAlert, ListOrdered, Map as MapIcon, Pencil, Plus, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useMarketEnabled } from '@/api/company';
import { useSellerWarehousesQuery, type SellerWarehouse } from '@/api/warehouse/warehouses';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { MapPanel, type MapPanelView, type MapRoute } from '@/components/domain/logistics/MapPanel';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';
import { StateFrame } from '@/patterns/StateFrame';

import { LocationsPanel } from '../locations/LocationsPanel';
import { staticColumns } from '../shared/columns';

import { WarehouseDialog } from './WarehouseDialog';

const col = createColumnHelper<SellerWarehouse>();

/** SCR-301 Magazyny (84 SCR-301.01 Dodaj, .02 wiersz → DLG-301, .03 mapa ↔ tabela; E1, X1 GEO_MISSING). */
export function WarehousesScreen() {
  const marketEnabled = useMarketEnabled();
  const { t } = useTranslation();
  const query = useSellerWarehousesQuery();
  const dialog = useUrlDialog('DLG-301');
  const [view, setView] = React.useState<MapPanelView>('map');
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const [panelId, setPanelId] = React.useState<string | null>(null);

  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const selected = rows.find(w => w.id === selectedId) ?? null;
  const panelWarehouse = rows.find(w => w.id === panelId) ?? rows[0] ?? null;
  const missingGeo = rows.filter(w => w.lat === null || w.lng === null);

  // One single-stop "route" per warehouse: MapPanel draws a numbered pin and lists it in its table view.
  const points = React.useMemo<MapRoute[]>(
    () =>
      rows.flatMap((w, index) =>
        w.lat === null || w.lng === null
          ? []
          : [
              {
                id: w.id,
                number: index + 1,
                name: `${w.code} · ${w.name}`,
                stops: [{ id: w.id, name: w.address, lat: w.lat, lng: w.lng }],
              },
            ]
      ),
    [rows]
  );

  const open = (id: string | null) => {
    setSelectedId(id);
    dialog.openDialog();
  };

  const columns: DataTableColumn<SellerWarehouse>[] = staticColumns([
    col.accessor('code', {
      header: t('warehouse.warehouses.columns.code'),
      meta: { label: t('warehouse.warehouses.columns.code'), width: '90px', mobile: 'subtitle' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('name', {
      header: t('warehouse.warehouses.columns.name'),
      meta: { label: t('warehouse.warehouses.columns.name'), mobile: 'title' },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
    col.accessor('address', {
      header: t('warehouse.warehouses.columns.address'),
      meta: { label: t('warehouse.warehouses.columns.address') },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
    col.accessor('docks', {
      header: t('warehouse.warehouses.columns.docks'),
      meta: { type: 'number', label: t('warehouse.warehouses.columns.docks'), width: '80px' },
      cell: info => <NumberCell>{info.getValue()}</NumberCell>,
    }),
    col.accessor('hours', {
      header: t('warehouse.warehouses.columns.hours'),
      meta: { label: t('warehouse.warehouses.columns.hours'), width: '170px' },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
    col.accessor('stockValue', {
      header: t('warehouse.warehouses.columns.stockValue'),
      meta: { type: 'number', label: t('warehouse.warehouses.columns.stockValue'), width: '150px' },
      cell: info => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
    }),
    col.accessor('fillPct', {
      header: t('warehouse.warehouses.columns.fill'),
      meta: {
        type: 'number',
        label: t('warehouse.warehouses.columns.fill'),
        width: '120px',
        mobile: 'trailing',
      },
      cell: info => <NumberCell>{`${info.getValue()} %`}</NumberCell>,
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            {
              label: t('warehouse.warehouses.edit'),
              icon: Pencil,
              onSelect: () => open(row.original.id),
            },
          ]}
        />
      ),
    }),
  ]);

  const addButton = (
    <Button onClick={() => open(null)}>
      <Plus aria-hidden />
      {t('warehouse.warehouses.add')}
    </Button>
  );
  const isEmpty = !query.isLoading && !query.isError && rows.length === 0;

  const header = {
    title: t('warehouse.warehouses.title'),
    subtitle: t(marketEnabled ? 'warehouse.warehouses.subtitle' : 'warehouse.warehouses.subtitleNoMarket', { count: rows.length }),
    actions: (
      <>
        <Button
          variant='outline'
          aria-pressed={view === 'table'}
          onClick={() => setView(view === 'map' ? 'table' : 'map')}
        >
          {view === 'map' ? <ListOrdered aria-hidden /> : <MapIcon aria-hidden />}
          {view === 'map' ? t('warehouse.warehouses.showTable') : t('warehouse.warehouses.showMap')}
        </Button>
        {addButton}
      </>
    ),
  };

  // SCR-301.04: zones and locations of one warehouse under the table.
  const locationsSection = panelWarehouse ? (
    <div className='mt-6 flex min-w-0 flex-col gap-3'>
      {rows.length > 1 ? (
        <div className='flex max-w-xs flex-col gap-1.5'>
          <span id='locations-warehouse-label' className='type-body-strong'>
            {t('warehouse.locations.warehouse')}
          </span>
          <Select value={panelWarehouse.id} onValueChange={setPanelId}>
            <SelectTrigger className='w-full' aria-labelledby='locations-warehouse-label'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {rows.map(w => (
                <SelectItem key={w.id} value={w.id}>
                  {`${w.code} · ${w.name}`}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      ) : null}
      <LocationsPanel warehouse={panelWarehouse} />
    </div>
  ) : null;

  return (
    <>
      {isEmpty ? (
        <div className='flex min-w-0 flex-col gap-6'>
          <PageHeader type='list' {...header} />
          <StateFrame type='empty' icon={Warehouse} title={t(marketEnabled ? 'warehouse.warehouses.empty' : 'warehouse.warehouses.emptyNoMarket')} />
        </div>
      ) : (
        <ListPage<SellerWarehouse>
          header={header}
          above={
            <>
              {missingGeo.length > 0 ? (
                <Alert tone='danger' layout='banner' data-error-code='GEO_MISSING'>
                  <CircleAlert aria-hidden />
                  <AlertTitle>{t('warehouse.warehouses.geoBanner.title')}</AlertTitle>
                  <AlertDescription>
                    {t('warehouse.warehouses.geoBanner.description', {
                      codes: missingGeo.map(w => w.code).join(', '),
                    })}
                  </AlertDescription>
                </Alert>
              ) : null}
              {view === 'map' && points.length > 0 ? (
                <Section aria-label={t('warehouse.warehouses.mapLabel')}>
                  <MapPanel
                    mode='routes'
                    routes={points}
                    view='map'
                    onViewChange={setView}
                    height={360}
                    label={t('warehouse.warehouses.mapLabel')}
                    onRouteSelect={id => open(id)}
                  />
                </Section>
              ) : null}
            </>
          }
          table={{
            label: t('warehouse.warehouses.tableLabel'),
            columns,
            data: rows,
            getRowId: w => w.id,
            loading: query.isLoading,
            error: query.isError ? { onRetry: () => void query.refetch() } : null,
            onRowClick: w => open(w.id),
          }}
        />
      )}
      {locationsSection}
      <WarehouseDialog warehouse={selected} open={dialog.open} onOpenChange={dialog.onOpenChange} />
    </>
  );
}
