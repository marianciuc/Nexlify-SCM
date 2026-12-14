import { Link, useNavigate } from '@tanstack/react-router';
import { History, Hourglass, Merge, PencilLine, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useProductProposalsQuery, type ProductProposal } from '@/api/catalog';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { OrderTimeline } from '@/components/domain/orders/OrderTimeline';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { daysUntil, EMPTY_VALUE, formatDate, formatDateTime } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';


const PAGE_SIZE = 20;

function ProposalStatus({ proposal }: { proposal: ProductProposal }) {
  const { t } = useTranslation();
  if (proposal.status === 'PROVISIONAL_CREATED') {
    return <StatusChip tone='warning' icon={Hourglass} label={t('supplier.sales.proposals.status.PROVISIONAL_CREATED')} />;
  }
  if (proposal.status === 'LINKED') return <StatusChip tone='success' icon={Merge} label={t('supplier.sales.proposals.status.LINKED')} />;
  return <StatusChip machine='productProposal' status={proposal.status} />;
}

/** SCR-212 Zgłoszenia produktów (PF-03 step 8). 84: .01 row → history, .02 Popraw i wyślij ponownie → SCR-208. */
export function ProposalsScreen({ sent }: { sent?: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useProductProposalsQuery();
  const [page, setPage] = React.useState(1);
  const proposals = React.useMemo(
    () => [...(query.data ?? [])].sort((a, b) => b.submittedAt.localeCompare(a.submittedAt)),
    [query.data],
  );
  const [expanded, setExpanded] = React.useState<string | null>(null);

  const resubmit = React.useCallback(
    (p: ProductProposal) => navigate({ to: '/supplier/catalog/new', search: { step: 'proposal', from: p.id } }),
    [navigate],
  );

  const columns = React.useMemo<DataTableColumn<ProductProposal>[]>(
    () => [
      {
        id: 'product',
        header: t('supplier.sales.proposals.table.product'),
        meta: { label: t('supplier.sales.proposals.table.product'), mobile: 'title' },
        cell: ({ row }) => (
          <div className='flex min-w-0 flex-col'>
            <span className='type-body truncate text-foreground'>{row.original.productName}</span>
            <span className='type-caption text-muted-foreground'>GTIN {row.original.gtin}</span>
          </div>
        ),
      },
      {
        id: 'status',
        header: t('supplier.sales.proposals.table.status'),
        meta: { label: t('supplier.sales.proposals.table.status'), width: '160px', mobile: 'trailing' },
        cell: ({ row }) => <ProposalStatus proposal={row.original} />,
      },
      {
        id: 'submitted',
        header: t('supplier.sales.proposals.table.submitted'),
        meta: { label: t('supplier.sales.proposals.table.submitted'), width: '160px' },
        cell: ({ row }) => {
          const recent = Date.now() - new Date(row.original.submittedAt).getTime() < 86_400_000;
          return recent ? formatDateTime(row.original.submittedAt) : formatDate(row.original.submittedAt);
        },
      },
      {
        id: 'expires',
        header: t('supplier.sales.proposals.table.expires'),
        meta: { label: t('supplier.sales.proposals.table.expires'), width: '150px' },
        cell: ({ row }) =>
          row.original.status === 'PROVISIONAL_CREATED' && row.original.expiresAt
            ? t('supplier.sales.proposals.table.expiresIn', { days: t('supplier.sales.common.days', { count: Math.max(0, daysUntil(row.original.expiresAt)) }) })
            : EMPTY_VALUE,
      },
      {
        id: 'result',
        header: t('supplier.sales.proposals.table.result'),
        meta: { label: t('supplier.sales.proposals.table.result'), width: '260px' },
        cell: ({ row }) => {
          const p = row.original;
          if (p.status === 'LINKED' && p.linkedProductName) return p.linkedProductName;
          if (p.status === 'REJECTED') return t('supplier.sales.proposals.table.reason', { reason: p.rejectReason ?? EMPTY_VALUE });
          if (p.status === 'APPROVED') return t('supplier.sales.proposals.table.newProduct');
          return EMPTY_VALUE;
        },
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const p = row.original;
          const actions: RowAction[] = [{ label: t('supplier.sales.proposals.table.history'), icon: History, onSelect: () => setExpanded(p.id) }];
          if (p.status === 'REJECTED' && p.draft) {
            actions.push({ label: t('supplier.sales.proposals.table.resubmit'), icon: PencilLine, onSelect: () => resubmit(p) });
          }
          return <ActionsCell label={t('supplier.sales.common.more')} actions={actions} />;
        },
      },
    ],
    [t, resubmit],
  );

  const sentProposal = sent ? proposals.find((p) => p.id === sent) : undefined;
  const rejected = !sentProposal ? proposals.find((p) => p.status === 'REJECTED' && p.draft) : undefined;
  const history = proposals.find((p) => p.id === expanded);

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <ListPage
        header={{
          eyebrow: <BackLink to='/supplier/offers'>{t('supplier.sales.proposals.back')}</BackLink>,
          title: t('supplier.sales.proposals.title'),
          subtitle: t('supplier.sales.proposals.subtitle'),
          actions: (
            <Link to='/supplier/catalog/new' search={{ step: 'find' }} className={buttonVariants()}>
              <Plus aria-hidden />
              {t('supplier.sales.proposals.add')}
            </Link>
          ),
        }}
        above={
          sentProposal ? (
            <Notice tone='success' title={t('supplier.sales.proposals.sentTitle')}>
              {t(`supplier.sales.proposals.sent.${sentProposal.status === 'LINKED' ? 'LINKED' : sentProposal.status === 'IN_REVIEW' ? 'IN_REVIEW' : 'PROVISIONAL_CREATED'}`, {
                name: sentProposal.productName,
              })}
            </Notice>
          ) : rejected ? (
            <Notice
              tone='danger'
              title={t('supplier.sales.proposals.rejectedTitle')}
              action={
                <Button variant='outline' size='sm' onClick={() => resubmit(rejected)}>
                  {t('supplier.sales.proposals.table.resubmit')}
                </Button>
              }
            >
              {t('supplier.sales.proposals.rejectedText', { name: rejected.productName, reason: rejected.rejectReason ?? EMPTY_VALUE })}
            </Notice>
          ) : null
        }
        table={{
          label: t('supplier.sales.proposals.table.label'),
          columns,
          data: proposals.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
          getRowId: (p) => p.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: (p) => setExpanded((current) => (current === p.id ? null : p.id)),
          empty: <EmptyState size='page' title={t('supplier.sales.proposals.empty')} description={t('supplier.sales.proposals.emptyText')} />,
        }}
        pagination={
          proposals.length > 0
            ? { page, pageSize: PAGE_SIZE, total: proposals.length, onPageChange: setPage, itemLabel: t('supplier.sales.proposals.itemLabel') }
            : undefined
        }
      />
      {history ? (
        <Section title={t('supplier.sales.proposals.history.title')} description={history.productName}>
          <OrderTimeline
            steps={history.history.map((entry, i) => ({
              key: `${entry.event}-${i}`,
              label: t(`supplier.sales.proposals.history.${entry.event}`, { note: entry.note ?? '' }),
              state: entry.event === 'rejected' ? 'Failed' : i === history.history.length - 1 ? 'Current' : 'Done',
              meta: formatDateTime(entry.at),
            }))}
          />
        </Section>
      ) : null}
    </div>
  );
}
