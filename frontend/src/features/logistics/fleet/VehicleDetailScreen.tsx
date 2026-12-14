import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Boxes, Inbox, Navigation, Pencil, Route as RouteIcon, Zap } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { ApiError } from '@/api/http';
import { useVehicleQuery, type VehicleTripRow } from '@/api/logistics';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { useUrlDialog } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { HistoryPanel } from '@/features/transport/history/HistoryPanel';
import { formatMoney, formatNumber, formatQuantity, intlLocale } from '@/lib/format';
import { DetailPage } from '@/patterns';

import { useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';
import { VehicleStatusChip } from '../shared/OpsStatusChip';

import { VehicleDialog } from './VehicleDialog';

const col = createColumnHelper<VehicleTripRow>();

/** SCR-409 Pojazd — szczegóły (/logistics/fleet/$vehicleId): type parameters, trips, mileage, CO₂ (82). */
export function VehicleDetailScreen({ vehicleId }: { vehicleId: string }) {
  const { t, i18n } = useTranslation();
  const lp = useLogisticsPath();
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = useVehicleQuery(vehicleId);
  const dialog = useUrlDialog('DLG-406');
  const v = query.data;
  useCrumbLabel(v?.plate);

  const columns = React.useMemo(
    () => [
      col.accessor('id', {
        header: t('logistics.vehicle.col.trip'),
        meta: { type: 'mono', width: '110px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('date', {
        header: t('logistics.vehicle.col.date'),
        meta: { width: '120px' },
        cell: c => <TextCell>{fmt.shortDate(c.getValue())}</TextCell>,
      }),
      col.accessor('route', {
        header: t('logistics.vehicle.col.route'),
        meta: { mobile: 'subtitle' },
        cell: c => (
          <TextCell title={c.getValue()} className='max-w-[15rem]'>
            {c.getValue()}
          </TextCell>
        ),
      }),
      col.accessor('km', {
        header: t('logistics.vehicle.col.km'),
        meta: { type: 'number', width: '96px' },
        cell: c => <NumberCell>{formatNumber(c.getValue())}</NumberCell>,
      }),
      col.accessor('fill', {
        header: t('logistics.vehicle.col.fill'),
        meta: { type: 'number', width: '130px' },
        cell: c => <NumberCell>{fmt.percent(c.getValue())}</NumberCell>,
      }),
    ],
    [t, fmt]
  );

  const back = <BackLink to={lp('/fleet')}>{t('logistics.vehicle.back')}</BackLink>;

  if (!v) {
    const notFound = query.error instanceof ApiError && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: vehicleId.toUpperCase().replace(/-/g, ' '), monoTitle: true }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : notFound || !query.isError
              ? {
                  type: 'notFound',
                  title: t('logistics.vehicle.notFoundTitle'),
                  description: t('logistics.vehicle.notFoundBody', { id: vehicleId }),
                  onBack: () => void navigate({ to: lp('/fleet') }),
                }
              : { type: 'error', onRetry: () => void query.refetch() }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const monthName = new Intl.DateTimeFormat(intlLocale(i18n.language as 'pl'), { month: 'long' }).format(
    new Date(`${v.month}-15T12:00:00`)
  );
  const co2Kg = v.kmMonth * v.type.co2PerKm;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: v.plate,
          monoTitle: true,
          status: <VehicleStatusChip status={v.status} serviceUntil={v.serviceUntil} size='md' />,
          meta: t('logistics.vehicle.meta', { description: v.description, type: v.type.label, depot: v.depot }),
          actions: (
            <Button variant='outline' onClick={dialog.openDialog}>
              <Pencil aria-hidden />
              {t('logistics.vehicle.edit')}
            </Button>
          ),
        }}
        above={
          <KpiGrid label={t('logistics.vehicle.kpiLabel')}>
            <KpiCard
              label={t('logistics.vehicle.trips', { month: monthName })}
              icon={RouteIcon}
              value={formatNumber(v.tripsMonth)}
              comparison={t('logistics.vehicle.tripsWeek', { count: v.tripsWeek })}
            />
            <KpiCard
              label={t('logistics.vehicle.km')}
              icon={Navigation}
              value={t('logistics.common.km', { value: formatNumber(v.kmMonth) })}
              comparison={monthName}
            />
            <KpiCard
              label={t('logistics.vehicle.fill')}
              icon={Boxes}
              value={v.fill ? fmt.percent(v.fill) : null}
              comparison={v.fill ? t('logistics.vehicle.fillComparison') : undefined}
            />
            <KpiCard
              label={t('logistics.vehicle.co2')}
              icon={Zap}
              value={co2Kg ? formatQuantity(co2Kg / 1000, 't', { maximumFractionDigits: 1 }) : null}
              comparison={t('logistics.vehicle.co2Comparison', {
                value: formatNumber(v.type.co2PerKm, { maximumFractionDigits: 2 }),
              })}
            />
          </KpiGrid>
        }
        aside={
          <Section title={t('logistics.vehicle.params')}>
            <KeyValueList
              items={[
                { id: 'payload', label: t('logistics.vehicle.payload'), value: formatQuantity(v.type.payloadKg, 'kg') },
                { id: 'pallets', label: t('logistics.vehicle.pallets'), value: formatNumber(v.type.pallets) },
                {
                  id: 'ldm',
                  label: t('logistics.vehicle.ldm'),
                  value: formatQuantity(v.type.ldm, 'm', { maximumFractionDigits: 1 }),
                },
                {
                  id: 'seal',
                  label: t('logistics.vehicle.seal'),
                  value: v.type.sealRequired ? t('logistics.vehicle.sealRequired') : t('logistics.vehicle.sealOptional'),
                },
                {
                  id: 'rate',
                  label: t('logistics.vehicle.rate'),
                  value: t('logistics.vehicle.rateValue', {
                    km: formatMoney(v.type.ratePerKm),
                    hour: formatMoney(v.type.ratePerHour, { trimZeros: true }),
                  }),
                },
              ]}
            />
          </Section>
        }
      >
        <Section title={t('logistics.vehicle.recent')} contentClassName='pt-3'>
          <DataTable
            label={t('logistics.vehicle.recentLabel')}
            columns={columns}
            data={v.recentTrips}
            getRowId={r => r.id}
            onRowClick={r => void navigate({ to: lp('/routes/$routeId'), params: { routeId: r.id } })}
            empty={<EmptyState size='inline' icon={Inbox} title={t('logistics.vehicle.recentEmpty')} />}
          />
        </Section>
        <div className='mt-5'>
          <HistoryPanel entityType='VEHICLE' entityId={v.id} />
        </div>
      </DetailPage>
      <VehicleDialog
        open={dialog.open}
        onOpenChange={dialog.onOpenChange}
        vehicle={v}
        onSaved={saved => {
          if (saved.id !== v.id)
            void navigate({ to: lp('/fleet/$vehicleId'), params: { vehicleId: saved.id }, replace: true });
        }}
      />
    </>
  );
}
