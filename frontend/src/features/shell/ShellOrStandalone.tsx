import { useRouterState } from '@tanstack/react-router';
import * as React from 'react';

import { BrandLockup } from '@/components/shell/BrandLockup';
import { hostWorkspace } from '@/components/shell/session-helpers';
import { canAccessWorkspace, resolveWorkspace, useAccessSubject } from '@/lib/access';
import { AppShell } from '@/patterns/AppShell';
import { MobileShell } from '@/patterns/MobileShell';
import useAuthStore from '@/service/auth/auth-store';

/**
 * Root-level state screens (404, service error) inside the shell of the workspace the URL belongs to
 * (Figma draws SCR-011/012 in the sidebar shell); anonymous visitors get a plain branded frame.
 */
export function ShellOrStandalone({ children }: { children: React.ReactNode }) {
  const isAuthenticated = useAuthStore((state) => state.isAuthenticated);
  const subject = useAccessSubject();
  const location = useRouterState({ select: (s) => s.location });

  if (isAuthenticated) {
    const owner = resolveWorkspace(location.pathname, location.search as Record<string, unknown>);
    const workspace = owner && canAccessWorkspace(subject, owner) ? owner : hostWorkspace(subject);
    if (workspace === 'driver') return <MobileShell>{children}</MobileShell>;
    if (workspace) return <AppShell workspace={workspace}>{children}</AppShell>;
  }

  return (
    <div className='flex min-h-dvh flex-col bg-background'>
      <header className='flex h-14 items-center border-b border-border px-4 md:px-8'>
        <BrandLockup />
      </header>
      <main id='main-content' className='flex flex-1 flex-col px-4 py-8 md:px-8'>
        {children}
      </main>
    </div>
  );
}
