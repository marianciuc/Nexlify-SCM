import { createFileRoute, Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, Check, CircleX, Merge } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { isProposalOpen, useProposalQuery } from '@/api/platform';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { ApproveProductDialog, LinkProductDialog, RejectProposalDialog } from '@/features/platform/moderation/ProposalDialogs';
import {
  ProposalBanners,
  ProposalComparisonSection,
  ProposalDataSection,
  ProposalPhotosSection,
} from '@/features/platform/moderation/ProposalSections';
import { formatDateTime } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns';

/** SCR-702 Zgłoszenie — przegląd — `/admin/catalog/moderation/$proposalId`, role CAT (vault 82) + DLG-701/702/703. */
export const Route = createFileRoute('/admin/catalog/moderation/$proposalId')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: ProposalReviewPage,
  staticData: { crumb: { label: 'admin.nav.moderationCrumb' } },
});

function ProposalReviewPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { proposalId } = Route.useParams();
  const query = useProposalQuery(proposalId);
  const approveDialog = useUrlDialog('DLG-701');
  const linkDialog = useUrlDialog('DLG-702');
  const rejectDialog = useUrlDialog('DLG-703');
  const proposal = query.data;
  const backToQueue = () => void navigate({ to: '/admin/catalog/moderation', search: {} });

  const back = (
    <Link
      to='/admin/catalog/moderation'
      className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}
    >
      <ArrowLeft aria-hidden />
      {t('admin.moderation.detail.back')}
    </Link>
  );

  if (!proposal) {
    const notFound = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ title: proposalId, eyebrow: back }}
        state={
          query.isError
            ? notFound
              ? {
                  type: 'notFound',
                  title: t('admin.moderation.detail.notFoundTitle'),
                  description: t('admin.moderation.detail.notFoundDescription', { id: proposalId }),
                  onBack: backToQueue,
                }
              : {
                  type: 'error',
                  title: t('admin.moderation.detail.loadError'),
                  correlationId: isApiError(query.error) ? query.error.correlationId : null,
                  onRetry: () => void query.refetch(),
                }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const open = isProposalOpen(proposal);

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: proposal.name,
          status: <StatusChip machine='productProposal' status={proposal.status} size='md' />,
          meta: t('admin.moderation.detail.meta', {
            seller: proposal.sellerName,
            date: formatDateTime(proposal.submittedAt),
            gtin: proposal.gtin,
          }),
          actions: (
            <>
              <Button variant='ghost' disabled={!open} onClick={rejectDialog.openDialog}>
                <CircleX aria-hidden />
                {t('admin.moderation.detail.actions.reject')}
              </Button>
              <Button variant='outline' disabled={!open || proposal.candidates.length === 0} onClick={linkDialog.openDialog}>
                <Merge aria-hidden />
                {t('admin.moderation.detail.actions.link')}
              </Button>
              <Button disabled={!open} onClick={approveDialog.openDialog}>
                <Check aria-hidden />
                {t('admin.moderation.detail.actions.approve')}
              </Button>
            </>
          ),
        }}
        aside={
          <>
            <ProposalDataSection proposal={proposal} />
            <ProposalPhotosSection proposal={proposal} />
          </>
        }
        asideLabel={t('admin.moderation.detail.data.title')}
      >
        <ProposalBanners proposal={proposal} />
        <ProposalComparisonSection proposal={proposal} />
      </DetailPage>
      <ApproveProductDialog proposal={proposal} open={approveDialog.open && open} onOpenChange={approveDialog.onOpenChange} onDone={backToQueue} />
      <LinkProductDialog proposal={proposal} open={linkDialog.open && open} onOpenChange={linkDialog.onOpenChange} onDone={backToQueue} />
      <RejectProposalDialog proposal={proposal} open={rejectDialog.open && open} onOpenChange={rejectDialog.onOpenChange} onDone={backToQueue} />
    </>
  );
}
