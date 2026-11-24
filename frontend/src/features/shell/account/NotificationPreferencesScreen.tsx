import { Lock, Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useNotificationPreferencesQuery, useSaveNotificationPreferencesMutation, type NotificationPreferences } from '@/api/account';
import { SwitchField } from '@/components/forms/SwitchField';
import { toast } from '@/components/overlays/toast';
import { NotificationPreferencesMatrix } from '@/components/shell/NotificationPreferencesMatrix';
import { useUnsavedChangesGuard } from '@/components/shell/useUnsavedChangesGuard';
import { Button } from '@/components/ui/button';
import { SettingsPage } from '@/patterns/SettingsPage';
import { StateFrame } from '@/patterns/StateFrame';

/** SCR-015 Ustawienia powiadomień (84 SCR-015.01 switch, .02 Zapisz → toast "Zapisano ustawienia"). */
export function NotificationPreferencesScreen() {
  const { t } = useTranslation();
  const query = useNotificationPreferencesQuery();
  const save = useSaveNotificationPreferencesMutation();
  const [draft, setDraft] = React.useState<NotificationPreferences | null>(null);
  const value = draft ?? query.data;
  const dirty = draft !== null && JSON.stringify(draft) !== JSON.stringify(query.data);
  const guard = useUnsavedChangesGuard({ when: dirty });

  const submit = async () => {
    if (!value) return;
    try {
      await save.mutateAsync(value);
      setDraft(null);
      toast.success(t('shell.toasts.settingsSaved'));
    } catch {
      toast.error(t('shell.preferences.saveFailed'));
    }
  };

  let content: React.ReactNode;
  if (query.isLoading) content = <StateFrame type='loading' loadingPreset='row' loadingCount={5} />;
  else if (query.isError || !value) content = <StateFrame type='error' onRetry={() => void query.refetch()} />;
  else
    content = (
      <>
        <NotificationPreferencesMatrix value={value} onChange={setDraft} disabled={save.isPending} />
        <div className='flex flex-col gap-3'>
          <SwitchField label={t('shell.preferences.sound')} checked={value.sound} onCheckedChange={(sound) => setDraft({ ...value, sound })} />
          <SwitchField label={t('shell.preferences.digest')} checked={value.dailyDigest} onCheckedChange={(dailyDigest) => setDraft({ ...value, dailyDigest })} />
        </div>
        <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <Lock aria-hidden className='mt-px size-4 shrink-0' />
          {t('shell.preferences.lockedNote')}
        </p>
      </>
    );

  return (
    <>
      <SettingsPage
        header={{
          title: t('shell.preferences.title'),
          subtitle: t('shell.preferences.subtitle'),
          actions: (
            <Button onClick={() => void submit()} loading={save.isPending} disabled={!value}>
              <Save aria-hidden />
              {t('shell.preferences.save')}
            </Button>
          ),
        }}
      >
        {content}
      </SettingsPage>
      {guard.dialog}
    </>
  );
}
