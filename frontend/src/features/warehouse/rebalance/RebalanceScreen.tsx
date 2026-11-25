import { Link } from '@tanstack/react-router';
import { ArrowLeft, Check, SlidersHorizontal } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useRebalanceProposalsQuery,
  useRebalanceThresholdsQuery,
  type RebalanceProposal,
  type RebalanceSide,
  type RebalanceThresholds,
} from '@/api/warehouse/rebalance';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { KeyValueList, Notice } from '@/features/supplier/common';
import { formatDateTime, formatMoney, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns/DetailPage';

import { AcceptRebalanceDialog } from './AcceptRebalanceDialog';
import { RejectProposalDialog } from './RejectProposalDialog';
import { ThresholdsDrawer } from './ThresholdsDrawer';

const DEFAULTS: RebalanceThresholds = { minCoverDays: 7, maxCoverDays: 21, targetCoverDays: 14, autoPropose: true };

/** SCR-315 Rebalansowanie (84 SCR-315.01 → DLG-311, .02 → DLG-312, .03 → DRW-301). */
export function RebalanceScreen() {
  const { t } = useTranslation();
  const proposals = useRebalanceProposalsQuery();
  const thresholdsQuery = useRebalanceThresholdsQuery();
  const acceptDialog = useUrlDialog('DLG-311');
  const rejectDialog = useUrlDialog('DLG-312');
  const drawer = useUrlDialog('DRW-301');
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const [stale, setStale] = React.useState(false);

  const thresholds = thresholdsQuery.data ?? DEFAULTS;
  const rows = proposals.data ?? [];
  const selected = rows.find(p => p.id === selectedId) ?? null;
  const pick = (id: string, openDialog: () => void) => {
    setSelectedId(id);
    openDialog();
  };

  const back = (
    <Link
      to='/supplier/inventory/transfers'
      className={buttonVariants({ variant: 'link', className: 'h-auto self-start px-0' })}
    >
      <ArrowLeft aria-hidden />
      {t('warehouse.rebalance.back')}
    </Link>
  );

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('warehouse.rebalance.title'),
          meta: t('warehouse.rebalance.subtitle', {
            min: thresholds.minCoverDays,
            max: thresholds.maxCoverDays,
            target: thresholds.targetCoverDays,
          }),
          actions: (
            <Button variant='outline' onClick={drawer.openDialog}>
              <SlidersHorizontal aria-hidden />
              {t('warehouse.rebalance.thresholdsButton')}
            </Button>
          ),
        }}
        above={
          stale ? (
            <Notice
              tone='danger'
              layout='banner'
              title={`${t('warehouse.errors.PROPOSAL_STALE.title')} (409 PROPOSAL_STALE)`}
              action={
                <Button
                  variant='outline'
                  size='sm'
                  onClick={() => {
                    setStale(false);
                    void proposals.refetch();
                  }}
                >
                  {t('warehouse.rebalance.refresh')}
                </Button>
              }
            >
              {t('warehouse.errors.PROPOSAL_STALE.description')}
            </Notice>
          ) : undefined
        }
        state={
          proposals.isLoading
            ? { type: 'loading' }
            : proposals.isError
              ? { type: 'error', onRetry: () => void proposals.refetch() }
              : rows.length === 0
                ? { type: 'empty', title: t('warehouse.rebalance.empty') }
                : null
        }
      >
        <ul className='grid gap-4 xl:grid-cols-2'>
          {rows.map(proposal => (
            <li key={proposal.id}>
              <ProposalCard
                proposal={proposal}
                thresholds={thresholds}
                onAccept={() => pick(proposal.id, acceptDialog.openDialog)}
                onReject={() => pick(proposal.id, rejectDialog.openDialog)}
              />
            </li>
          ))}
        </ul>
        <Notice tone='info' title={t('warehouse.rebalance.staleNote.title')}>
          {t('warehouse.rebalance.staleNote.text')}
        </Notice>
      </DetailPage>
      {selected ? (
        <>
          <AcceptRebalanceDialog
            proposal={selected}
            open={acceptDialog.open}
            onOpenChange={acceptDialog.onOpenChange}
            onStale={() => setStale(true)}
          />
          <RejectProposalDialog
            proposal={selected}
            open={rejectDialog.open}
            onOpenChange={rejectDialog.onOpenChange}
            onStale={() => setStale(true)}
          />
        </>
      ) : null}
      <ThresholdsDrawer thresholds={thresholds} open={drawer.open} onOpenChange={drawer.onOpenChange} />
    </>
  );
}

function ProposalCard({
  proposal,
  thresholds,
  onAccept,
  onReject,
}: {
  proposal: RebalanceProposal;
  thresholds: RebalanceThresholds;
  onAccept: () => void;
  onReject: () => void;
}) {
  const { t } = useTranslation();
  const side = (s: RebalanceSide) =>
    s.onHand === undefined
      ? t('warehouse.rebalance.cover', { warehouse: s.warehouseCode, count: s.coverDays })
      : t('warehouse.rebalance.coverWithStock', {
          warehouse: s.warehouseCode,
          count: s.coverDays,
          stock: formatQuantity(s.onHand),
        });
  // Recipient urgency: far below the minimum → danger, otherwise warning.
  const critical = proposal.recipient.coverDays * 3 <= thresholds.minCoverDays * 2;
  const profitable = Number(proposal.benefit) >= Number(proposal.price) * 2;

  return (
    <Section title={proposal.productName} className='h-full'>
      <KeyValueList
        items={[
          { label: t('warehouse.rebalance.donor'), value: side(proposal.donor) },
          {
            label: t('warehouse.rebalance.recipient'),
            value: (
              <span className={critical ? 'text-status-danger-fg' : 'text-status-warning-fg'}>
                {side(proposal.recipient)}
              </span>
            ),
          },
          {
            label: t('warehouse.rebalance.quantity'),
            value:
              proposal.coverAfterDays === undefined
                ? formatQuantity(proposal.quantity)
                : t('warehouse.rebalance.quantityAfter', {
                    quantity: formatQuantity(proposal.quantity),
                    warehouse: proposal.recipient.warehouseCode,
                    count: proposal.coverAfterDays,
                  }),
          },
          {
            label: t('warehouse.rebalance.benefit'),
            value: (
              <span className={cn(profitable && 'text-status-success-fg')}>{formatMoney(proposal.benefit)}</span>
            ),
            separated: true,
          },
          { label: t('warehouse.rebalance.price'), value: formatMoney(proposal.price) },
          { label: t('warehouse.rebalance.validUntil'), value: formatDateTime(proposal.validUntil) },
        ]}
      />
      <div className='mt-4 flex flex-wrap items-center gap-2'>
        <Button variant='ghost' onClick={onReject}>
          {t('warehouse.rebalance.reject.open')}
        </Button>
        <Button onClick={onAccept} aria-label={`${t('warehouse.rebalance.accept.open')}: ${proposal.productName}`}>
          <Check aria-hidden />
          {t('warehouse.rebalance.accept.open')}
        </Button>
      </div>
    </Section>
  );
}
