import { Check, Copy } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { CreatedConnection } from '@/api/company';
import { Notice } from '@/components/feedback/Notice';
import { Button } from '@/components/ui/button';

import { CodeWell, InfoDialog, useCopyToClipboard } from '../common';

/**
 * DLG-809 Klucz API: the secret is shown once (right after creating a connection or generating a new key); the only
 * way out is "Zapisałem klucz". The example call shows how the key logs a machine in (WS-0b).
 */
export function ApiKeyDialog({ created, onConfirm }: { created: CreatedConnection | null; onConfirm: () => void }) {
  const { t } = useTranslation();
  const copy = useCopyToClipboard();
  // Keep the last content while the dialog animates out.
  const lastRef = React.useRef<CreatedConnection | null>(null);
  if (created) lastRef.current = created;
  const shown = created ?? lastRef.current;

  return (
    <InfoDialog
      open={Boolean(created)}
      onOpenChange={() => undefined}
      dismissible={false}
      title={t('company.integrations.keyDialog.title')}
      description={shown ? t('company.integrations.keyDialog.description', { name: shown.connection.name }) : undefined}
      footer={
        <Button onClick={onConfirm} data-testid='api-key-confirm'>
          <Check aria-hidden />
          {t('company.integrations.keyDialog.confirm')}
        </Button>
      }
    >
      <Notice tone='warning' title={t('company.integrations.keyDialog.warningTitle')}>
        {t('company.integrations.keyDialog.warningText')}
      </Notice>
      <div data-testid='api-key-secret'>
        <CodeWell label={t('company.integrations.keyDialog.keyLabel')}>{shown?.secret}</CodeWell>
      </div>
      <Button variant='outline' className='justify-self-start' onClick={() => shown && void copy(shown.secret, t('company.integrations.keyDialog.copied'))}>
        <Copy aria-hidden />
        {t('company.integrations.keyDialog.copy')}
      </Button>
      <CodeWell label={t('company.integrations.keyDialog.usageLabel')}>{`curl -H "Authorization: ApiKey ${shown?.secret ?? ''}" \\\n  https://<host>/api/v1/imports`}</CodeWell>
    </InfoDialog>
  );
}
