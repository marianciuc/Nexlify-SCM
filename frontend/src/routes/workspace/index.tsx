import { Navigate, createFileRoute, redirect } from '@tanstack/react-router';
import { Info } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { displayName, rememberWorkspace } from '@/components/shell/session-helpers';
import { WorkspaceCard } from '@/components/shell/WorkspaceCard';
import {
  WORKSPACES,
  WORKSPACE_ORDER,
  accessibleWorkspaces,
  getWorkspaceLanding,
  useAccessSubject,
  type WorkspaceId,
} from '@/lib/access';
import { AuthLayout } from '@/patterns/AuthLayout';
import { StateFrame } from '@/patterns/StateFrame';
import useAuthStore from '@/service/auth/auth-store';

/** SCR-007 Wybór przestrzeni roboczej (ALL): cards by roles + capabilities, auto-redirect with one workspace. */
export const Route = createFileRoute('/workspace/')({
  beforeLoad: async () => {
    await useAuthStore.getState().init();
    if (!useAuthStore.getState().isAuthenticated) throw redirect({ to: '/auth/login' });
  },
  component: WorkspacePickerPage,
});

function WorkspacePickerPage() {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  const user = useAuthStore((state) => state.userData);
  const accessible = accessibleWorkspaces(subject);

  if (accessible.length === 1) {
    const only = accessible[0]!;
    const landing = getWorkspaceLanding(subject, only);
    if (landing) {
      rememberWorkspace(only);
      return <Navigate to={landing} replace />;
    }
  }

  // Workspaces the user has a role for, blocked only by a missing company capability (e.g. SELL).
  // One note per missing capability set (Sprzedaż and Magazyn both need SELL → one note).
  const seen = new Set<string>();
  const blocked = WORKSPACE_ORDER.filter(
    (id) => !accessible.includes(id) && WORKSPACES[id].roles.some((role) => subject.roles.includes(role))
  ).flatMap((id) => {
    const missing = WORKSPACES[id].capabilities.filter((cap) => !subject.capabilities?.includes(cap));
    const key = missing.join(',');
    if (!missing.length || seen.has(key)) return [];
    seen.add(key);
    return [{ id, missing }];
  });

  const name = displayName(user);
  const subtitle = user?.companyName
    ? t('shell.workspacePicker.subtitle', { name, company: user.companyName })
    : t('shell.workspacePicker.subtitleNoCompany', { name });

  return (
    <AuthLayout size='lg' title={t('shell.workspacePicker.title')} footnote={accessible.length ? t('shell.workspacePicker.remember') : undefined}>
      <p className='type-body text-muted-foreground'>{subtitle}</p>
      {accessible.length === 0 ? (
        <StateFrame type='noPermission' size='section' title={t('shell.states.noWorkspaceTitle')} description={t('shell.states.noWorkspaceText')} />
      ) : (
        <ul className='grid gap-4 sm:grid-cols-2 lg:grid-cols-3'>
          {accessible.map((id: WorkspaceId) => (
            <li key={id}>
              <WorkspaceCard workspace={id} to={getWorkspaceLanding(subject, id) ?? undefined} onOpen={rememberWorkspace} />
            </li>
          ))}
        </ul>
      )}
      {blocked.map(({ id, missing }) => (
        <p key={id} className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <Info aria-hidden className='mt-px size-4 shrink-0' />
          {t('shell.workspacePicker.needsCapability', { title: t(`${WORKSPACES[id].i18nKey}.title`), capability: missing.join(', ') })}
        </p>
      ))}
    </AuthLayout>
  );
}
