import { Outlet, redirect } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { hostWorkspace } from '@/components/shell/session-helpers';
import { useAccessSubject } from '@/lib/access';
import { AppShell } from '@/patterns/AppShell';
import { AuthLayout } from '@/patterns/AuthLayout';
import { MobileShell } from '@/patterns/MobileShell';
import { StateFrame } from '@/patterns/StateFrame';
import useAuthStore from '@/service/auth/auth-store';

/** `beforeLoad` of the shared (ALL) routes: signed-in users only. */
export async function requireSignedIn(): Promise<void> {
  await useAuthStore.getState().init();
  if (!useAuthStore.getState().isAuthenticated) throw redirect({ to: '/auth/login' });
}

/**
 * Layout of the screens shared by every workspace (/notifications, /settings/*): rendered in the shell of
 * the last used workspace (Figma draws them in the "Zakupy" shell), the driver keeps the mobile shell.
 */
export function SharedShell() {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  const workspace = hostWorkspace(subject);
  if (workspace === 'driver') return <MobileShell />;
  if (workspace) return <AppShell workspace={workspace}>{<Outlet />}</AppShell>;
  return (
    <AuthLayout size='md'>
      <StateFrame type='noPermission' size='section' title={t('shell.states.noWorkspaceTitle')} description={t('shell.states.noWorkspaceText')} />
    </AuthLayout>
  );
}
