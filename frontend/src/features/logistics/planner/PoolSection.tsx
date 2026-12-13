import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Copy, List, PackageCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { PoolShipment } from '@/api/logistics';
import { DataPagination } from '@/components/data/DataPagination';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatDeliveryWindow, formatNumber, formatQuantity } from '@/lib/format';

import { useIsPartnerWorkspace, useLogisticsPath } from '../shared/base';
import { shipmentSource } from '../shared/shipment-source';

const col = createColumnHelper<PoolShipment>();
const PAGE_SIZES = [5, 20, 50];

/** Window `20.11, 12–16` (Figma pool table: whole hours, en dash). */
function shortWindow(s: PoolShipment) {
  return formatDeliveryWindow(s.windowFrom, s.windowTo).replace(/:00/g, '');
}

export interface PoolSectionProps {
  shipments: PoolShipment[];
  loading: boolean;
  error: boolean;
  onRetry: () => void;
  dateLabel: string;
}

/** SCR-402 "Pula przesyłek": shipments READY_FOR_PLANNING for the pool date (82: seller, receiver, window, HU, weight, LDM). */
export function PoolSection({ shipments, loading, error, onRetry, dateLabel }: PoolSectionProps) {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const partner = useIsPartnerWorkspace();
  const navigate = useNavigate();
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(PAGE_SIZES[0]!);

  React.useEffect(() => setPage(1), [dateLabel]);

  const columns = React.useMemo(
    () => [
      col.accessor('number', {
        enableSorting: false,
        header: t('logistics.planner.pool.col.shipment'),
        meta: { type: 'mono', width: '190px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.display({
        id: 'parties',
        enableSorting: false,
        header: t('logistics.planner.pool.col.parties'),
        meta: { label: t('logistics.planner.pool.col.parties'), mobile: 'subtitle' },
        cell: c => (
          <TextCell>
            {t('logistics.planner.pool.parties', {
              sender: c.row.original.sender,
              receiver: c.row.original.receiver,
            })}
          </TextCell>
        ),
      }),
      ...(partner
        ? [
            col.display({
              id: 'source',
              enableSorting: false,
              header: t('transport.source.col'),
              meta: { label: t('transport.source.col'), width: '190px' },
              cell: c => {
                const source = shipmentSource(c.row.original);
                return (
                  <TextCell>
                    {(source.kind === 'TRANSFER'
                      ? t('logistics.transfers.col.transfer')
                      : t(`transport.source.${source.kind}`, { number: source.reference ?? '' })
                    ).trim()}
                  </TextCell>
                );
              },
            }),
          ]
        : []),
      col.accessor('lane', {
        enableSorting: false,
        header: t('logistics.planner.pool.col.lane'),
        meta: { width: '190px' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.display({
        id: 'window',
        enableSorting: false,
        header: t('logistics.planner.pool.col.window'),
        meta: { label: t('logistics.planner.pool.col.window'), width: '120px' },
        cell: c => <TextCell>{shortWindow(c.row.original)}</TextCell>,
      }),
      col.display({
        id: 'hu',
        enableSorting: false,
        header: t('logistics.planner.pool.col.huWeight'),
        meta: { label: t('logistics.planner.pool.col.huWeight'), width: '120px' },
        cell: c => (
          <TextCell>
            {t('logistics.planner.pool.huWeight', {
              hu: c.row.original.hu,
              weight: formatQuantity(c.row.original.weightKg, 'kg'),
            })}
          </TextCell>
        ),
      }),
      col.accessor('ldm', {
        enableSorting: false,
        header: t('logistics.planner.pool.col.ldm'),
        meta: { type: 'number', width: '70px', mobile: 'trailing' },
        cell: c => (
          <NumberCell>
            {formatNumber(c.getValue(), { maximumFractionDigits: 1, minimumFractionDigits: 1 })}
          </NumberCell>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[
              {
                label: t('logistics.common.copyNumber'),
                icon: Copy,
                onSelect: () => {
                  void navigator.clipboard?.writeText(c.row.original.number);
                  toast.success(t('logistics.common.copied', { value: c.row.original.number }));
                },
              },
              {
                label: t('logistics.planner.pool.openAll'),
                icon: List,
                onSelect: () => void navigate({ to: lp('/pool') }),
              },
            ]}
          />
        ),
      }),
    ],
    [t, navigate, lp, partner]
  );

  const rows = shipments.slice((page - 1) * pageSize, page * pageSize);

  return (
    <Section
      title={t('logistics.planner.pool.title')}
      contentClassName='pt-3'
      actions={
        <Link to={lp('/pool')} className={buttonVariants({ variant: 'ghost', size: 'sm' })}>
          <List aria-hidden />
          {t('logistics.planner.pool.openAll')}
        </Link>
      }
    >
      <DataTable
        label={t('logistics.planner.pool.label', { date: dateLabel })}
        columns={columns}
        data={rows}
        getRowId={r => r.id}
        loading={loading}
        loadingRows={5}
        error={error ? { onRetry } : null}
        empty={
          <EmptyState
            size='inline'
            icon={PackageCheck}
            title={t('logistics.planner.pool.emptyTitle')}
            description={t('logistics.planner.pool.emptyBody')}
          />
        }
        footer={
          shipments.length > 0 ? (
            <DataPagination
              page={page}
              pageSize={pageSize}
              total={shipments.length}
              onPageChange={setPage}
              onPageSizeChange={size => {
                setPageSize(size);
                setPage(1);
              }}
              pageSizeOptions={PAGE_SIZES}
              itemLabel={t('logistics.planner.pool.itemLabel')}
            />
          ) : undefined
        }
      />
    </Section>
  );
}
