import { zodResolver } from '@hookform/resolvers/zod';
import { Ban, Info, Lock, LockOpen, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useBlockCompanyMutation, useCompanyQuery, useUnblockCompanyMutation } from '@/api/platform/companies-queries';
import type { CompanyBlockReason } from '@/api/platform/companies-types';
import { FormFieldSelect, FormFieldTextarea } from '@/components/forms/common';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Form } from '@/components/ui/form';
import { useAuth } from '@/hooks/useAuthContext';
import { useCan } from '@/lib/access';
import { formatNip } from '@/lib/format';

import { operationError } from '../common/errors';

const REASONS: CompanyBlockReason[] = ['REVERIFICATION_MISSED', 'FRAUD_SUSPECTED', 'PAYMENT_ARREARS', 'TERMS_VIOLATION', 'OTHER'];
const NOTE_MAX = 500;

export interface BlockCompanyDialogProps {
  company: { id: string; name: string; nip: string; blocked: boolean };
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onDone?: () => void;
}

/**
 * DLG-714 Zablokuj firmę (Figma 112:7714): reason + internal note; active orders continue, new orders and offers
 * are refused. On a BLOCKED company the same dialog unblocks ("Odblokuj", 84 SCR-722.01).
 */
export function BlockCompanyDialog({ company, open, onOpenChange, onDone }: BlockCompanyDialogProps) {
  const { t } = useTranslation();
  const { user } = useAuth();
  const by = user ? `${user.firstName} ${user.lastName}`.trim() : undefined;
  const block = useBlockCompanyMutation();
  const unblock = useUnblockCompanyMutation();
  const mutation = company.blocked ? unblock : block;

  const schema = React.useMemo(
    () =>
      z.object({
        reason: company.blocked ? z.string() : z.enum(['REVERIFICATION_MISSED', 'FRAUD_SUSPECTED', 'PAYMENT_ARREARS', 'TERMS_VIOLATION', 'OTHER'], {
          required_error: t('admin.companies.block.reasonRequired'),
          invalid_type_error: t('admin.companies.block.reasonRequired'),
        }),
        note: z.string().trim().min(1, t('admin.companies.block.noteRequired')).max(NOTE_MAX),
      }),
    [company.blocked, t]
  );
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { reason: undefined as unknown as string, note: '' } });

  React.useEffect(() => {
    if (open) {
      form.reset({ reason: undefined as unknown as string, note: '' });
      block.reset();
      unblock.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      if (company.blocked) {
        await unblock.mutateAsync({ companyId: company.id, note: values.note.trim(), by });
        toast.success(t('admin.companies.block.toastUnblocked'), { description: company.name });
      } else {
        await block.mutateAsync({ companyId: company.id, reason: values.reason as CompanyBlockReason, note: values.note.trim(), by });
        toast.success(t('admin.companies.block.toastBlocked'), { description: company.name });
      }
      onOpenChange(false);
      onDone?.();
    } catch {
      // shown in the dialog Alert
    }
  });

  const mode = company.blocked ? 'unblock' : 'block';

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t(`admin.companies.block.${mode}Title`)}
      description={`${company.name} · NIP ${formatNip(company.nip)}`}
      submitLabel={
        <>
          {company.blocked ? <LockOpen aria-hidden /> : <Lock aria-hidden />}
          {t(`admin.companies.block.${mode}Submit`)}
        </>
      }
      destructive={!company.blocked}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={operationError(t, mutation.error, 'admin.companies')}
    >
      <Form {...form}>
        {company.blocked ? null : (
          <FormFieldSelect
            control={form.control}
            name='reason'
            label={t('admin.companies.block.reason')}
            required
            placeholder={t('admin.companies.block.reasonPlaceholder')}
            className='sm:w-60'
            options={REASONS.map((value) => ({ value, label: t(`admin.companies.block.reasons.${value}`) }))}
          />
        )}
        <FormFieldTextarea
          control={form.control}
          name='note'
          label={t('admin.companies.block.note')}
          required
          placeholder={t(`admin.companies.block.${mode}NotePlaceholder`)}
          maxLength={NOTE_MAX}
          showCount
        />
        {company.blocked ? (
          <Alert tone='info' layout='inline'>
            <Info aria-hidden />
            <AlertTitle className='line-clamp-none'>{t('admin.companies.block.unblockInfoTitle')}</AlertTitle>
            <AlertDescription>{t('admin.companies.block.unblockInfoDescription')}</AlertDescription>
          </Alert>
        ) : (
          <Alert tone='warning' layout='inline'>
            <TriangleAlert aria-hidden />
            <AlertTitle className='line-clamp-none'>{t('admin.companies.block.warningTitle')}</AlertTitle>
            <AlertDescription>{t('admin.companies.block.warningDescription')}</AlertDescription>
          </Alert>
        )}
      </Form>
    </FormDialog>
  );
}

/**
 * "Zablokuj firmę" button + DLG-714 (`?dialog=DLG-714`) for screens outside SCR-722 — SCR-712 Wniosek KYB
 * (84 SCR-712.06). Hidden without `company.block`; switches to "Odblokuj" when the company is already blocked.
 */
export function CompanyBlockAction({ companyId, name, nip, className }: { companyId: string; name: string; nip: string; className?: string }) {
  const { t } = useTranslation();
  const canBlock = useCan('company.block');
  const dialog = useUrlDialog('DLG-714');
  const company = useCompanyQuery(companyId);
  if (!canBlock) return null;
  const blocked = Boolean(company.data?.block);
  return (
    <>
      <Button variant='ghost' className={className} onClick={dialog.openDialog}>
        {blocked ? <LockOpen aria-hidden /> : <Ban aria-hidden />}
        {blocked ? t('admin.companies.detail.unblock') : t('admin.companies.detail.block')}
      </Button>
      <BlockCompanyDialog
        company={{ id: companyId, name: company.data?.name ?? name, nip: company.data?.nip ?? nip, blocked }}
        open={dialog.open}
        onOpenChange={dialog.onOpenChange}
      />
    </>
  );
}
