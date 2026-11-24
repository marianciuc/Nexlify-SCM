import { zodResolver } from '@hookform/resolvers/zod';
import { Info, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import {
  useApproveProposalMutation,
  useCatalogCategoryOptionsQuery,
  useLinkProposalMutation,
  useRejectProposalMutation,
  type ProductProposal,
  type ProposalRejectReason,
} from '@/api/platform';
import { FormFieldInput, FormFieldSelect, FormFieldTextarea } from '@/components/forms/common';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Form } from '@/components/ui/form';
import { formatNumber } from '@/lib/format';

import { operationError } from '../common/errors';

interface ProposalDialogProps {
  proposal: ProductProposal;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** After a successful decision (84: → SCR-701). */
  onDone: () => void;
}

const COMMENT_MAX = 500;
/** Decimal litres with "," or "." (e.g. 10, 2,5). */
const LITRES = /^\d{1,4}([.,]\d{1,3})?$/;

function InfoNote({ children }: { children: React.ReactNode }) {
  return (
    <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
      <Info aria-hidden className='mt-px size-4 shrink-0' />
      {children}
    </p>
  );
}

// -------------------------------------------------------------------------------- DLG-701 approve

/** DLG-701 Zatwierdź produkt: correct name, category and capacity before publishing to the master catalog. */
export function ApproveProductDialog({ proposal, open, onOpenChange, onDone }: ProposalDialogProps) {
  const { t } = useTranslation();
  const approve = useApproveProposalMutation();
  const categories = useCatalogCategoryOptionsQuery();
  const schema = React.useMemo(
    () =>
      z.object({
        name: z.string().trim().min(1, t('admin.moderation.approve.nameRequired')).max(200),
        categoryId: z.string().min(1, t('admin.moderation.approve.categoryRequired')),
        volume: z.string().trim().refine((v) => v === '' || LITRES.test(v), t('admin.moderation.approve.volumeInvalid')),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback(
    (): Values => ({
      // Catalog naming convention: capacity after a comma ("… Pro, 10 l").
      name: proposal.name.replace(/ (\d+(?:[.,]\d+)?) l$/, ', $1 l'),
      categoryId: proposal.categoryId,
      volume: proposal.attributes.volumeL ? formatNumber(proposal.attributes.volumeL) : '',
    }),
    [proposal]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      approve.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await approve.mutateAsync({
        proposalId: proposal.id,
        name: values.name.trim(),
        categoryId: values.categoryId,
        volumeL: values.volume.replace(',', '.'),
      });
      toast.success(t('admin.moderation.detail.toasts.approved'), { description: values.name.trim() });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.moderation.approve.title')}
      description={t('admin.moderation.approve.description')}
      submitLabel={t('admin.moderation.approve.submit')}
      onSubmit={submit}
      submitting={approve.isPending}
      error={operationError(t, approve.error, 'admin.moderation')}
    >
      <Form {...form}>
        <FormFieldInput control={form.control} name='name' label={t('admin.moderation.approve.name')} required />
        <FormFieldSelect
          control={form.control}
          name='categoryId'
          label={t('admin.moderation.approve.category')}
          required
          className='sm:w-[248px]'
          placeholder={t('admin.moderation.approve.categoryPlaceholder')}
          disabled={categories.isLoading}
          options={(categories.data ?? []).map((c) => ({ value: c.id, label: c.path.join(' › ') }))}
        />
        {proposal.attributes.volumeL !== null ? (
          <FormFieldInput control={form.control} name='volume' label={t('admin.moderation.approve.volume')} inputMode='decimal' suffix='l' />
        ) : null}
        <InfoNote>{t('admin.moderation.approve.note', { seller: proposal.sellerName })}</InfoNote>
      </Form>
    </FormDialog>
  );
}

// ----------------------------------------------------------------------------------- DLG-702 link

/** DLG-702 Połącz z produktem: pick the master, see what moves; volume mismatch warning; 422 MERGE_CYCLE. */
export function LinkProductDialog({ proposal, open, onOpenChange, onDone }: ProposalDialogProps) {
  const { t } = useTranslation();
  const link = useLinkProposalMutation();
  const schema = React.useMemo(() => z.object({ target: z.string().min(1) }), []);
  type Values = z.infer<typeof schema>;
  const first = proposal.candidates[0]?.productId ?? '';
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { target: first } });
  const targetId = useWatch({ control: form.control, name: 'target' });
  const target = proposal.candidates.find((c) => c.productId === targetId);
  const volumeMismatch = Boolean(
    target?.attributes.volumeL && proposal.attributes.volumeL && target.attributes.volumeL !== proposal.attributes.volumeL
  );

  React.useEffect(() => {
    if (open) {
      form.reset({ target: first });
      link.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  React.useEffect(() => {
    // A different master clears the previous MERGE_CYCLE error.
    if (link.isError) link.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [targetId]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await link.mutateAsync({ proposalId: proposal.id, targetProductId: values.target });
      toast.success(t('admin.moderation.detail.toasts.linked'), { description: target?.name });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.moderation.link.title')}
      description={t('admin.moderation.link.description')}
      submitLabel={t('admin.moderation.link.submit')}
      onSubmit={submit}
      submitting={link.isPending}
      error={operationError(t, link.error, 'admin.moderation')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='target'
          label={t('admin.moderation.link.target')}
          className='w-full'
          options={proposal.candidates.map((c) => ({
            value: c.productId,
            label: t('admin.moderation.link.targetOption', { name: c.name, gtin: c.gtin }),
          }))}
        />
        <KeyValueList
          items={[
            {
              id: 'offers',
              label: t('admin.moderation.link.offers'),
              value: t('admin.moderation.link.offersValue', { count: proposal.activeOffers, seller: proposal.sellerName }),
            },
            { id: 'orders', label: t('admin.moderation.link.orders'), value: formatNumber(proposal.salesCount ?? 0) },
            { id: 'proposal', label: t('admin.moderation.link.proposal'), value: t('admin.moderation.link.proposalValue') },
          ]}
        />
        {volumeMismatch && !link.isError ? (
          <Alert tone='warning' layout='inline'>
            <TriangleAlert aria-hidden />
            <AlertTitle className='line-clamp-none'>{t('admin.moderation.link.volumeWarnTitle')}</AlertTitle>
            <AlertDescription>
              {t('admin.moderation.link.volumeWarnDescription', {
                candidate: formatNumber(target!.attributes.volumeL),
                proposal: formatNumber(proposal.attributes.volumeL),
              })}
            </AlertDescription>
          </Alert>
        ) : null}
      </Form>
    </FormDialog>
  );
}

// --------------------------------------------------------------------------------- DLG-703 reject

const REJECT_REASONS: ProposalRejectReason[] = ['DUPLICATE', 'INCOMPLETE', 'WRONG_CATEGORY', 'POLICY', 'OTHER'];

/** DLG-703 Odrzuć zgłoszenie: reason + comment for the seller (destructive). */
export function RejectProposalDialog({ proposal, open, onOpenChange, onDone }: ProposalDialogProps) {
  const { t } = useTranslation();
  const reject = useRejectProposalMutation();
  const schema = React.useMemo(
    () =>
      z.object({
        reason: z.enum(['DUPLICATE', 'INCOMPLETE', 'WRONG_CATEGORY', 'POLICY', 'OTHER'], {
          errorMap: () => ({ message: t('admin.moderation.reject.reasonRequired') }),
        }),
        comment: z.string().trim().min(1, t('admin.moderation.reject.commentRequired')).max(COMMENT_MAX),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback((): Values => {
    const top = proposal.candidates[0];
    return {
      reason: 'DUPLICATE',
      comment: top ? t('admin.moderation.reject.commentDefault', { name: top.name, gtin: top.gtin }) : '',
    };
  }, [proposal, t]);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      reject.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await reject.mutateAsync({ proposalId: proposal.id, reason: values.reason, comment: values.comment.trim() });
      toast.success(t('admin.moderation.detail.toasts.rejected'), { description: proposal.name });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.moderation.reject.title')}
      description={t('admin.moderation.reject.description', { name: proposal.name, seller: proposal.sellerName })}
      submitLabel={t('admin.moderation.reject.submit')}
      destructive
      onSubmit={submit}
      submitting={reject.isPending}
      error={operationError(t, reject.error, 'admin.moderation')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          label={t('admin.moderation.reject.reason')}
          required
          className='sm:w-[248px]'
          placeholder={t('admin.moderation.reject.reasonPlaceholder')}
          options={REJECT_REASONS.map((value) => ({ value, label: t(`admin.moderation.reject.reasons.${value}`) }))}
        />
        <FormFieldTextarea
          control={form.control}
          name='comment'
          label={t('admin.moderation.reject.comment')}
          required
          maxLength={COMMENT_MAX}
          showCount
        />
        <InfoNote>{t('admin.moderation.reject.note')}</InfoNote>
      </Form>
    </FormDialog>
  );
}
