import { RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRotateConnectionKeyMutation, type CreatedConnection, type IntegrationConnection } from '@/api/company';
import { Field } from '@/components/forms';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { companyError } from '../common';

/** How long the replaced key keeps working (minutes); 0 = it stops at once. */
const GRACE_OPTIONS = [0, 15, 60, 1440] as const;

/** WS-0b "Wygeneruj nowy klucz": new secret for the same connection, the old one optionally overlaps for a while. */
export function RotateKeyDialog({
  open,
  onOpenChange,
  connection,
  onRotated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  connection: IntegrationConnection;
  onRotated: (created: CreatedConnection) => void;
}) {
  const { t } = useTranslation();
  const rotate = useRotateConnectionKeyMutation();
  const [grace, setGrace] = React.useState<number>(0);
  const { reset } = rotate;

  React.useEffect(() => {
    if (open) {
      setGrace(0);
      reset();
    }
  }, [open, reset]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.connection.rotateDialog.title', { key: connection.keyMask })}
      description={t('company.connection.rotateDialog.description', { name: connection.name })}
      submitLabel={
        <>
          <RefreshCw aria-hidden />
          {t('company.connection.rotateDialog.submit')}
        </>
      }
      submitting={rotate.isPending}
      error={companyError(t, rotate.error)}
      onSubmit={() => rotate.mutate({ connectionId: connection.id, graceMinutes: grace }, { onSuccess: onRotated })}
    >
      <Field label={t('company.connection.rotateDialog.grace')} hint={t('company.connection.rotateDialog.graceHint')}>
        <Select value={String(grace)} onValueChange={(value) => setGrace(Number(value))}>
          <SelectTrigger className='w-full sm:w-60' data-testid='rotate-grace'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {GRACE_OPTIONS.map((option) => (
              <SelectItem key={option} value={String(option)}>
                {t(`company.connection.rotateDialog.graceOption.${option}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
    </FormDialog>
  );
}
