import { createFileRoute, Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, Ban, Check, CircleX, Mail } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { isKybCaseOpen, useKybCaseQuery, useRecheckRegistriesMutation } from '@/api/platform';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { KybCaseStatusChip, KybTierBadge } from '@/features/platform/verification/KybBadges';
import {
  KybCaseBanners,
  KybDecisionSection,
  KybDocumentsSection,
  KybRegistriesSection,
  KybRiskSection,
} from '@/features/platform/verification/KybCaseSections';
import { ApproveCompanyDialog, RejectCaseDialog, RequestInfoDialog } from '@/features/platform/verification/KybDialogs';
import { formatDateTime, formatNip } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns';

/** SCR-712 Wniosek KYB — `/admin/verification/$caseId`, role VER (vault 82) + DLG-711/712/713. */
export const Route = createFileRoute('/admin/verification/$caseId')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: KybCasePage,
  staticData: { crumb: { label: 'admin.nav.verificationCrumb' } },
});

function KybCasePage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { caseId } = Route.useParams();
  const caseQuery = useKybCaseQuery(caseId);
  const recheck = useRecheckRegistriesMutation();
  const approveDialog = useUrlDialog('DLG-712');
  const requestDialog = useUrlDialog('DLG-711');
  const rejectDialog = useUrlDialog('DLG-713');
  const kybCase = caseQuery.data;
  const backToQueue = () => void navigate({ to: '/admin/verification', search: {} });

  const back = (
    <Link to='/admin/verification' className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}>
      <ArrowLeft aria-hidden />
      {t('admin.verification.detail.back')}
    </Link>
  );

  const notFound = caseQuery.isError && isApiError(caseQuery.error) && caseQuery.error.status === 404;
  const state = caseQuery.isLoading
    ? ({ type: 'loading' } as const)
    : notFound
      ? ({
          type: 'notFound',
          title: t('admin.verification.detail.notFoundTitle'),
          description: t('admin.verification.detail.notFoundDescription', { id: caseId }),
          onBack: backToQueue,
        } as const)
      : caseQuery.isError
        ? ({
            type: 'error',
            title: t('admin.verification.detail.loadError'),
            correlationId: isApiError(caseQuery.error) ? caseQuery.error.correlationId : null,
            onRetry: () => void caseQuery.refetch(),
          } as const)
        : null;

  if (!kybCase) {
    return <DetailPage header={{ title: caseId, eyebrow: back }} state={state ?? { type: 'loading' }}>{null}</DetailPage>;
  }

  const open = isKybCaseOpen(kybCase);
  const runRecheck = async () => {
    try {
      await recheck.mutateAsync(kybCase.id);
      toast.success(t('admin.verification.detail.toasts.rechecked'));
    } catch {
      toast.error(t('admin.platform.errors.saveTitle'), { onRetry: () => void runRecheck() });
    }
  };

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: kybCase.companyName,
          status: (
            <span className='flex flex-wrap items-center gap-2'>
              <KybCaseStatusChip kybCase={kybCase} size='md' />
              <KybTierBadge kybCase={kybCase} withScore />
            </span>
          ),
          meta: t('admin.verification.detail.meta', {
            nip: formatNip(kybCase.nip),
            date: formatDateTime(kybCase.submittedAt),
            capabilities: kybCase.requestedCapabilities.map((c) => t(`admin.verification.capability.${c}`)).join(', '),
          }),
          actions: (
            <>
              <Button variant='ghost' disabled title={t('admin.verification.detail.actions.blockHint')} className='hidden xl:inline-flex'>
                <Ban aria-hidden />
                {t('admin.verification.detail.actions.block')}
              </Button>
              <Button variant='outline' disabled={!open} onClick={rejectDialog.openDialog}>
                <CircleX aria-hidden />
                {t('admin.verification.detail.actions.reject')}
              </Button>
              <Button variant='outline' disabled={!open} onClick={requestDialog.openDialog}>
                <Mail aria-hidden />
                {t('admin.verification.detail.actions.requestInfo')}
              </Button>
              <Button disabled={!open} onClick={approveDialog.openDialog}>
                <Check aria-hidden />
                {t('admin.verification.detail.actions.approve')}
              </Button>
            </>
          ),
        }}
        aside={
          <>
            <KybRiskSection kybCase={kybCase} />
            <KybDecisionSection kybCase={kybCase} />
          </>
        }
        asideLabel={t('admin.verification.detail.decision.title')}
      >
        <KybCaseBanners kybCase={kybCase} />
        <KybRegistriesSection kybCase={kybCase} onRecheck={() => void runRecheck()} rechecking={recheck.isPending} />
        <KybDocumentsSection kybCase={kybCase} />
      </DetailPage>
      <ApproveCompanyDialog kybCase={kybCase} open={approveDialog.open && open} onOpenChange={approveDialog.onOpenChange} onDone={backToQueue} />
      <RequestInfoDialog kybCase={kybCase} open={requestDialog.open && open} onOpenChange={requestDialog.onOpenChange} onDone={backToQueue} />
      <RejectCaseDialog kybCase={kybCase} open={rejectDialog.open && open} onOpenChange={rejectDialog.onOpenChange} onDone={backToQueue} />
    </>
  );
}
