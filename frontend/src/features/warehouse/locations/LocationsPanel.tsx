import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Lock, MapPin, Pencil, Plus, Tag } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useHasFeature } from '@/api/company';
import {
  useLocationsQuery,
  useZonesQuery,
  type LocationView,
  type ZoneView,
} from '@/api/warehouse/locations';
import type { SellerWarehouse } from '@/api/warehouse/warehouses';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { useCan } from '@/lib/access';

import { PrintLabelsDialog } from '../labels/PrintLabelsDialog';
import { staticColumns } from '../shared/columns';

import { LocationDialog } from './LocationDialog';

const zoneCol = createColumnHelper<ZoneView>();
const locationCol = createColumnHelper<LocationView>();

type Editing = { mode: 'zone' | 'location'; item: ZoneView | LocationView | null } | null;

/**
 * Zones and locations of one warehouse (SCR-301). Without the BIN_LOCATIONS plan feature the warehouse has one
 * default location and the structure is read-only; the plan page explains how to get shelves and zones.
 */
export function LocationsPanel({ warehouse }: { warehouse: SellerWarehouse }) {
  const { t } = useTranslation();
  const binLocations = useHasFeature('BIN_LOCATIONS');
  const canManage = useCan('product.manage');
  const zones = useZonesQuery(warehouse.id);
  const locations = useLocationsQuery(warehouse.id);
  const [editing, setEditing] = React.useState<Editing>(null);
  const [labelsFor, setLabelsFor] = React.useState<LocationView | null>(null);

  const zoneRows = zones.data ?? [];
  const allLocations = locations.data ?? [];
  const locationRows = binLocations ? allLocations : allLocations.filter(l => l.isDefault);
  const defaultLocation = allLocations.find(l => l.isDefault);
  const manage = binLocations && canManage;

  const zoneColumns: DataTableColumn<ZoneView>[] = staticColumns([
    zoneCol.accessor('code', {
      header: t('warehouse.locations.columns.code'),
      meta: { type: 'mono', label: t('warehouse.locations.columns.code'), width: '160px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    zoneCol.accessor('name', {
      header: t('warehouse.locations.columns.name'),
      meta: { label: t('warehouse.locations.columns.name'), mobile: 'subtitle' },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
    zoneCol.accessor('kind', {
      header: t('warehouse.locations.columns.kind'),
      meta: { label: t('warehouse.locations.columns.kind'), width: '160px' },
      cell: info => <TextCell>{t(`warehouse.locations.kind.${info.getValue()}`)}</TextCell>,
    }),
    zoneCol.display({
      id: 'count',
      header: t('warehouse.locations.columns.locations'),
      meta: { type: 'number', label: t('warehouse.locations.columns.locations'), width: '110px' },
      cell: ({ row }) => <TextCell>{String(allLocations.filter(l => l.zoneId === row.original.id).length)}</TextCell>,
    }),
    zoneCol.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) =>
        manage ? (
          <ActionsCell
            actions={[
              { label: t('warehouse.locations.edit'), icon: Pencil, onSelect: () => setEditing({ mode: 'zone', item: row.original }) },
            ]}
          />
        ) : null,
    }),
  ]);

  const locationColumns: DataTableColumn<LocationView>[] = staticColumns([
    locationCol.accessor('code', {
      header: t('warehouse.locations.columns.code'),
      meta: { type: 'mono', label: t('warehouse.locations.columns.code'), width: '200px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    locationCol.accessor('zoneCode', {
      header: t('warehouse.locations.columns.zone'),
      meta: { label: t('warehouse.locations.columns.zone'), mobile: 'subtitle' },
      cell: info => <TextCell>{info.getValue() ?? '—'}</TextCell>,
    }),
    locationCol.display({
      id: 'state',
      header: t('warehouse.locations.columns.state'),
      meta: { type: 'status', label: t('warehouse.locations.columns.state'), width: '170px', mobile: 'trailing' },
      cell: ({ row }) => (
        <StatusCell>
          {row.original.isDefault ? (
            <StatusChip tone='info' label={t('warehouse.locations.state.default')} />
          ) : (
            <StatusChip
              tone={row.original.active ? 'success' : 'neutral'}
              label={t(row.original.active ? 'warehouse.locations.state.active' : 'warehouse.locations.state.inactive')}
            />
          )}
        </StatusCell>
      ),
    }),
    locationCol.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            { label: t('warehouse.labels.print'), icon: Tag, onSelect: () => setLabelsFor(row.original) },
            ...(manage
              ? [{ label: t('warehouse.locations.edit'), icon: Pencil, onSelect: () => setEditing({ mode: 'location' as const, item: row.original }) }]
              : []),
          ]}
        />
      ),
    }),
  ]);

  return (
    <>
      <Section
        title={t('warehouse.locations.title')}
        description={t('warehouse.locations.description', { warehouse: `${warehouse.code} · ${warehouse.name}` })}
        flush
        actions={
          manage ? (
            <>
              <Button variant='outline' size='sm' onClick={() => setEditing({ mode: 'zone', item: null })}>
                <Plus aria-hidden />
                {t('warehouse.locations.addZone')}
              </Button>
              <Button size='sm' onClick={() => setEditing({ mode: 'location', item: null })}>
                <Plus aria-hidden />
                {t('warehouse.locations.addLocation')}
              </Button>
            </>
          ) : undefined
        }
      >
        {!binLocations ? (
          <div className='flex flex-col gap-3 border-b border-border px-4 py-4'>
            <InfoNote icon={Lock} iconClassName='mt-0'>
              {t('warehouse.locations.locked', { location: defaultLocation?.code ?? '—' })}
            </InfoNote>
            <Link to='/company/subscription' className={buttonVariants({ variant: 'outline', size: 'sm', className: 'self-start' })}>
              {t('warehouse.locations.upgrade')}
            </Link>
          </div>
        ) : null}
        {binLocations ? (
          <div className='border-b border-border'>
            <h3 className='type-body-strong px-4 pt-3'>{t('warehouse.locations.zones')}</h3>
            <DataTable
              label={t('warehouse.locations.zonesTable')}
              columns={zoneColumns}
              data={zoneRows}
              getRowId={z => z.id}
              loading={zones.isLoading}
              stickyHeader={false}
              empty={<EmptyState size='inline' icon={MapPin} title={t('warehouse.locations.zonesEmpty')} />}
            />
          </div>
        ) : null}
        <div>
          <h3 className='type-body-strong px-4 pt-3'>{t('warehouse.locations.locations')}</h3>
          <DataTable
            label={t('warehouse.locations.locationsTable')}
            columns={locationColumns}
            data={locationRows}
            getRowId={l => l.id}
            loading={locations.isLoading}
            stickyHeader={false}
            empty={<EmptyState size='inline' icon={MapPin} title={t('warehouse.locations.locationsEmpty')} />}
          />
        </div>
      </Section>
      <LocationDialog
        mode={editing?.mode ?? 'location'}
        warehouseId={warehouse.id}
        zones={zoneRows}
        item={editing?.item ?? null}
        open={editing !== null}
        onOpenChange={open => !open && setEditing(null)}
      />
      <PrintLabelsDialog
        open={labelsFor !== null}
        onOpenChange={open => !open && setLabelsFor(null)}
        subject={{ kind: 'locations', items: labelsFor ? [{ locationId: labelsFor.id, name: labelsFor.code }] : [] }}
      />
    </>
  );
}
