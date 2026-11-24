import { History, Info, KeyRound, UserRound } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRequestDataExportMutation } from '@/api/account';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';

import { StatusChecklist } from './StatusChecklist';

export interface GdprExportDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** "Anna Kowalska · a.kowalska@braci-nowak.pl" */
  subject: React.ReactNode;
}

/** DLG-002 Eksport danych osobowych (Dialog md 560, NFR-007): what goes into the JSON, link by e-mail. */
export function GdprExportDialog({ open, onOpenChange, subject }: GdprExportDialogProps) {
  const { t } = useTranslation();
  const exportData = useRequestDataExportMutation();

  const submit = async () => {
    try {
      await exportData.mutateAsync();
      toast.success(t('shell.toasts.exportRequested'));
      onOpenChange(false);
    } catch {
      // the FormDialog error slot shows the failure
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('shell.gdpr.title')}
      description={subject}
      submitLabel={t('shell.gdpr.submit')}
      onSubmit={() => void submit()}
      submitting={exportData.isPending}
      error={exportData.isError ? { title: t('shell.gdpr.errorTitle'), description: t('components.error.errorText') } : null}
    >
      <p className='type-body text-foreground'>{t('shell.gdpr.contains')}</p>
      <StatusChecklist
        items={[
          { id: 'account', icon: UserRound, label: t('shell.gdpr.account'), caption: t('shell.gdpr.accountCaption') },
          { id: 'roles', icon: KeyRound, label: t('shell.gdpr.roles'), caption: t('shell.gdpr.rolesCaption') },
          { id: 'activity', icon: History, label: t('shell.gdpr.activity'), caption: t('shell.gdpr.activityCaption') },
        ]}
      />
      <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
        <Info aria-hidden className='mt-px size-4 shrink-0' />
        {t('shell.gdpr.note')}
      </p>
    </FormDialog>
  );
}
GdprExportDialog.displayName = 'GdprExportDialog';
