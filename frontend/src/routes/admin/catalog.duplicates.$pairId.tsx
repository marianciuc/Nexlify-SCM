import { createFileRoute, Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, Merge, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useDismissPairMutation, useDuplicatePairQuery } from '@/api/platform/catalog-admin-queries';
import type { MergeAttributeKey, MergeSide } from '@/api/platform/catalog-admin-types';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { PairStatusChip, ScoreChip } from '@/features/platform/catalog/common';
import {
  MergeComparisonTable,
  MergeConfirmDialog,
  MergeOffersSections,
  type MergeChoices,
} from '@/features/platform/catalog/MergeSections';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns';

/** SCR-704 Scalanie produktów — `/admin/catalog/duplicates/$pairId`, role CAT (vault 82) + DLG-704 (`?dialog=DLG-704`). */
export const Route = createFileRoute('/admin/catalog/duplicates/$pairId')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string; scenario?: string } => ({
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
  }),
  component: MergePage,
  staticData: { crumb: { label: 'admin.nav.duplicatesCrumb' } },
});

function MergePage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { pairId } = Route.useParams();
  const query = useDuplicatePairQuery(pairId);
  const dismiss = useDismissPairMutation();
  const mergeDialog = useUrlDialog('DLG-704');
  const [choices, setChoices] = React.useState<MergeChoices>({});
  const onChoose = React.useCallback((key: MergeAttributeKey, side: MergeSide) => setChoices((prev) => ({ ...prev, [key]: side })), []);
  const pair = query.data;
  const backToList = () => void navigate({ to: '/admin/catalog/duplicates', search: {} });

  const back = (
    <Link
      to='/admin/catalog/duplicates'
      search={{}}
      className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}
    >
      <ArrowLeft aria-hidden />
      {t('admin.catalogAdmin.merge.back')}
    </Link>
  );

  if (!pair) {
    const notFound = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ title: t('admin.catalogAdmin.merge.title'), eyebrow: back }}
        state={
          query.isError
            ? notFound
              ? {
                  type: 'notFound',
                  title: t('admin.catalogAdmin.merge.notFoundTitle'),
                  description: t('admin.catalogAdmin.merge.notFoundDescription'),
                  onBack: backToList,
                }
              : {
                  type: 'error',
                  title: t('admin.catalogAdmin.merge.loadError'),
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

  const pending = pair.status === 'PENDING';
  const markDifferent = () =>
    dismiss.mutate(pair.id, {
      onSuccess: () => {
        toast.success(t('admin.catalogAdmin.toasts.different'), { description: `${pair.a.name} ≠ ${pair.b.name}` });
        backToList();
      },
      onError: () => toast.error(t('admin.platform.errors.saveTitle')),
    });

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('admin.catalogAdmin.merge.title'),
          status: pending ? <ScoreChip score={pair.score} /> : <PairStatusChip status={pair.status} size='md' />,
          meta: t('admin.catalogAdmin.merge.subtitle'),
          actions: (
            <>
              <Button variant='outline' disabled={!pending || dismiss.isPending} onClick={markDifferent}>
                <X aria-hidden />
                {t('admin.catalogAdmin.merge.different')}
              </Button>
              <Button disabled={!pending} onClick={mergeDialog.openDialog}>
                <Merge aria-hidden />
                {t('admin.catalogAdmin.merge.merge')}
              </Button>
            </>
          ),
        }}
      >
        <MergeComparisonTable pair={pair} choices={choices} onChoose={onChoose} disabled={!pending} />
        <MergeOffersSections pair={pair} />
      </DetailPage>
      <MergeConfirmDialog
        pair={pair}
        choices={choices}
        open={mergeDialog.open && pending}
        onOpenChange={mergeDialog.onOpenChange}
        onDone={backToList}
      />
    </>
  );
}
